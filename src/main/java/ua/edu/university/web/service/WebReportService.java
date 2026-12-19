package ua.edu.university.web.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.lowagie.text.pdf.PdfReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import ua.edu.university.api.*;
import ua.edu.university.model.Coordinate;
import ua.edu.university.util.*;
import ua.edu.university.web.dto.ReportRequest;
import ua.edu.university.web.dto.SearchResponse;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Веб-аналог ReportCoordinator: збирає дані, генерує графіки,
 * завантажує статичні карти і збирає PDF без залежностей від JavaFX.
 */
@Service
public class WebReportService {
    private static final Logger logger = LoggerFactory.getLogger(WebReportService.class);

    private final GeoApiService geoApiService = new GeoApiService();
    private final CadastreApiService cadastreApiService = new CadastreApiService();
    private final ExchangeRateService exchangeRateService = new ExchangeRateService();
    private final ElevationApiService elevationApiService = new ElevationApiService();
    private final DomRiaApiService domRiaService = new DomRiaApiService();
    private final WeatherApiService weatherService = new WeatherApiService();
    private final OverpassApiService overpassService = new OverpassApiService();
    private final InsolationApiService insolationService = new InsolationApiService();
    private final CountryContextService countryService = new CountryContextService();
    private final ClaudeAnalysisService claudeService = new ClaudeAnalysisService();
    private final PdfReportService pdfService = new PdfReportService();
    private final StaticMapService mapService;
    // 6 незалежних AI-запитів на звіт; запускаємо їх паралельно, щоб не
    // впиратись у клієнтський таймаут (див. коміт про паралелізацію), але
    // пул навмисно менший за 6 — усі 6 одночасно надто часто впирались у
    // ліміт одночасних з'єднань на боці Anthropic API (частина запитів
    // рвалась з'єднанням замість чистого 429, і навіть 3 ретраї це не
    // рятували, бо ліміт не встигав звільнитись).
    private final ExecutorService aiExecutor = Executors.newFixedThreadPool(2);
    // Збір даних лишається послідовним, але кожен крок іде через цей пул,
    // щоб його можна було обмежити в часі: таймаут повертає керування
    // навіть коли зовнішній сервіс ще тримає з'єднання. Пул кешований,
    // бо відпущена по таймауту задача ще дотягує свій HTTP-запит — його
    // власна межа задана через api.request.timeout.seconds.
    private final ExecutorService dataExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "report-data");
        t.setDaemon(true);
        return t;
    });

    public WebReportService(StaticMapService mapService) {
        this.mapService = mapService;
    }

    // ── Search ────────────────────────────────────────────────────────────

    public SearchResponse search(String query) throws Exception {
        Coordinate coordinate = performSearch(query.trim());
        if (coordinate == null) return null;

        List<Coordinate> boundaries = resolveBoundaries(coordinate);
        double areaSqM = computeArea(coordinate, boundaries);

        double elevation = elevationApiService.getElevation(
                coordinate.getLatitude(), coordinate.getLongitude());
        coordinate.setAverageElevation(elevation);
        coordinate.setSuitabilityScore(SuitabilityCalculator.calculateFromElevation(elevation));

        double rate = exchangeRateService.getCurrentUsdRate();
        double uahPrice = LandAnalysisService.calculateUahPrice(areaSqM);
        double usdPrice = LandAnalysisService.calculateUsdPrice(uahPrice, rate);

        OptionalDouble market = domRiaService.getMarketPricePerSqM(
                coordinate.getLatitude(), coordinate.getLongitude());
        if (market.isPresent()) {
            uahPrice = market.getAsDouble() * areaSqM;
            usdPrice = LandAnalysisService.calculateUsdPrice(uahPrice, rate);
        }

        SearchResponse resp = new SearchResponse();
        resp.setLat(coordinate.getLatitude());
        resp.setLon(coordinate.getLongitude());
        resp.setAreaSqM(areaSqM);
        resp.setPerimeterM(GeoAnalysisUtil.calculatePerimeter(boundaries));
        resp.setAreaHa(String.format(Locale.US, "%.4f га", areaSqM / 10000));
        resp.setElevation(Elevation.isKnown(elevation) ? elevation : null);
        resp.setSuitability(coordinate.getSuitabilityScore());
        resp.setPriceUah(String.format(Locale.US, "%,.2f ₴", uahPrice));
        resp.setPriceUsd(String.format(Locale.US, "$%,.0f", usdPrice));
        resp.setRate(rate);
        resp.setGeoJson(coordinate.getGeoJson());

        if (boundaries != null) {
            resp.setBoundaries(boundaries.stream()
                    .map(c -> new SearchResponse.LatLon(c.getLatitude(), c.getLongitude()))
                    .collect(Collectors.toList()));
        }
        return resp;
    }

    // ── Time budget ──────────────────────────────────────────────────────

    /** Крок збору даних, якому дозволено кинути перевірену помилку. */
    @FunctionalInterface
    private interface Step<T> {
        T run() throws Exception;
    }

    /**
     * Загальний дедлайн на звіт. Поки кожен зовнішній виклик був
     * необмеженим у часі, один «тихий» сервіс підвішував увесь запит, і
     * клієнт отримував обрив замість PDF. Тепер прострочений крок віддає
     * фолбек, звіт складається з того, що встигло прийти, і відповідь
     * завжди доходить до браузера.
     */
    private static final class Budget {
        private static final int DEFAULT_TOTAL_SECONDS = 150;
        private static final int DEFAULT_PER_CALL_SECONDS = 20;
        private static final int DEFAULT_PER_MAP_SECONDS = 25;

        private final long deadlineNanos;
        private final Duration perCall;
        private final Duration perMap;

        Budget() {
            this.deadlineNanos = System.nanoTime() + Duration.ofSeconds(
                    seconds("report.budget.seconds", DEFAULT_TOTAL_SECONDS)).toNanos();
            this.perCall = Duration.ofSeconds(
                    seconds("report.budget.per.call.seconds", DEFAULT_PER_CALL_SECONDS));
            this.perMap = Duration.ofSeconds(
                    seconds("report.budget.per.map.seconds", DEFAULT_PER_MAP_SECONDS));
        }

        /** ConfigManager віддає 0 на відсутній ключ, а 0 тут означав би «без межі». */
        private static int seconds(String key, int fallback) {
            int value = ConfigManager.getIntProperty(key);
            return value > 0 ? value : fallback;
        }

        Duration remaining() {
            long left = deadlineNanos - System.nanoTime();
            return left > 0 ? Duration.ofNanos(left) : Duration.ZERO;
        }

        Duration forCall() { return min(perCall, remaining()); }

        Duration forMap() { return min(perMap, remaining()); }

        private static Duration min(Duration a, Duration b) {
            return a.compareTo(b) <= 0 ? a : b;
        }
    }

    /** Виконує крок у межах бюджету; при простроченні віддає fallback. */
    private <T> T within(Duration limit, String what, T fallback, Step<T> step) {
        if (limit.isZero()) {
            logger.warn("Бюджет звіту вичерпано — крок '{}' пропущено", what);
            return fallback;
        }
        try {
            return CompletableFuture.supplyAsync(() -> {
                        try {
                            return step.run();
                        } catch (Exception e) {
                            logger.warn("Крок '{}' завершився помилкою: {}", what, e.getMessage());
                            return fallback;
                        }
                    }, dataExecutor)
                    .completeOnTimeout(fallback, limit.toMillis(), TimeUnit.MILLISECONDS)
                    .join();
        } catch (Exception e) {
            logger.warn("Крок '{}' не вдався: {}", what, e.getMessage());
            return fallback;
        }
    }

    /** Чекає на AI-аналіз у межах решти бюджету; null → заглушка нижче. */
    private String awaitAi(CompletableFuture<String> future, Budget budget, String what) {
        if (future == null) return null;
        Duration left = budget.remaining();
        if (left.isZero()) {
            logger.warn("Бюджет звіту вичерпано — AI-аналіз '{}' не дочекались", what);
            return null;
        }
        try {
            return future.get(left.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            logger.warn("AI-аналіз '{}' не дочекались: {}", what, e.getMessage());
            return null;
        }
    }

    // ── Report generation ────────────────────────────────────────────────

    /**
     * PDF разом із тим, що панель «Готові звіти» показує без розбору файлу.
     *
     * @param pages    кількість сторінок, або -1, якщо порахувати не вдалося
     * @param coverage частка ваги чинників КП, для яких є дані (1.0 — усі шість)
     */
    public record ReportResult(byte[] pdf, double suitability, int pages, double coverage) {
    }

    /** @param weights ваги чинників КП, уже перевірені контролером */
    public ReportResult generateReport(ReportRequest req, SuitabilityWeights weights) throws Exception {
        String tempDir = "Reports/temp/" + UUID.randomUUID() + "/";
        new File(tempDir).mkdirs();

        try {
            double lat = req.getLat();
            double lon = req.getLon();
            List<Coordinate> boundaries = toCoordinates(req.getBoundaries());
            double elevation = req.getElevation() != null ? req.getElevation() : Elevation.UNKNOWN;

            Budget budget = new Budget();

            // Phase 1: collect API data
            // Усе нижче приймає null як «даних немає» (див. null-перевірки в
            // PlotFactsBuilder, SuitabilityCalculator, PdfReportService та
            // InfraAnnotator), тож прострочений крок не ламає звіт.
            logger.info("Collecting API data for ({}, {})", lat, lon);
            JsonObject climateData = within(budget.forCall(), "climate", null,
                    () -> weatherService.getClimateStatistics(lat, lon));
            JsonObject monthlyData = within(budget.forCall(), "monthly weather", null,
                    () -> weatherService.getMonthlyData(lat, lon));
            JsonObject infraDetails = within(budget.forCall(), "infrastructure", null,
                    () -> overpassService.getInfrastructureDetails(lat, lon));
            String dayLength = within(budget.forCall(), "day length", null,
                    () -> insolationService.getDayLength(lat, lon));
            JsonObject country = within(budget.forCall(), "regional context", null,
                    () -> countryService.getRegionalContext());
            JsonObject geoAddress = within(budget.forCall(), "reverse geocode", null,
                    () -> geoApiService.getReverseGeocode(lat, lon));
            JsonArray poiData = within(budget.forCall(), "POI", null,
                    () -> overpassService.getNearbyPOIs(lat, lon));
            double[] cornerElevations = within(budget.forCall(), "corner elevations", null,
                    () -> fetchCornerElevations(boundaries));

            JsonObject annualMonthly = within(budget.forCall(), "annual weather", null,
                    () -> weatherService.getYearlyMonthlyData(lat, lon));
            File annualChart = annualMonthly != null
                    ? MonthlyClimateChart.generate(annualMonthly, tempDir + "annual.png") : null;

            File weatherChart = null;
            if (monthlyData != null) {
                weatherChart = WeatherChartGenerator.generateFile(
                        monthlyData.has("daily") ? monthlyData.getAsJsonObject("daily") : monthlyData,
                        tempDir + "weather.png");
            }

            double suitability = SuitabilityCalculator.calculate(elevation, infraDetails, climateData, weights);

            // Phase 2: map images + AI analyses
            Set<String> layers = new HashSet<>(req.getLayers() != null ? req.getLayers() : List.of());
            Map<String, String> aiAnalyses = new HashMap<>();
            boolean ai = req.isAiEnabled();

            // Без цього блоку модель отримує самі координати і домислює
            // місцевість — у звітах з'являлись твердження, що прямо
            // суперечили таблицям на тій самій сторінці.
            String facts = PlotFactsBuilder.build(
                    req.getAreaHa(), elevation, cornerElevations, boundaries,
                    geoAddress, infraDetails, climateData, poiData, dayLength);

            // Kick off all AI calls concurrently right away — they're
            // independent of each other and of map-image generation below,
            // so there's no reason to pay for them one at a time.
            CompletableFuture<String> infraF = (ai && layers.contains("SCHEME"))
                    ? CompletableFuture.supplyAsync(() -> claudeService.getInfrastructureAnalysis(lat, lon, facts), aiExecutor) : null;
            CompletableFuture<String> terrainF = (ai && layers.contains("TERRAIN"))
                    ? CompletableFuture.supplyAsync(() -> claudeService.getTerrainAnalysis(lat, lon, facts), aiExecutor) : null;
            CompletableFuture<String> demF = (ai && layers.contains("DEM"))
                    ? CompletableFuture.supplyAsync(() -> claudeService.getDemAnalysis(lat, lon, facts), aiExecutor) : null;
            CompletableFuture<String> ndviF = (ai && layers.contains("NDVI"))
                    ? CompletableFuture.supplyAsync(() -> claudeService.getNdviAnalysis(lat, lon, facts), aiExecutor) : null;
            CompletableFuture<String> satF = (ai && layers.contains("SATELLITE"))
                    ? CompletableFuture.supplyAsync(() -> claudeService.getSatelliteRetrospective(lat, lon, facts), aiExecutor) : null;
            CompletableFuture<String> slopeF = (ai && layers.contains("SLOPE"))
                    ? CompletableFuture.supplyAsync(() -> claudeService.getSlopeAnalysis(lat, lon, facts), aiExecutor) : null;

            StaticMapService.PlotInfo plotInfo = new StaticMapService.PlotInfo(
                    req.getTitle(), req.getAreaHa(), req.getPriceUah(), req.getPriceUsd(),
                    elevation, lat, lon);

            // Карти теж під бюджетом: пошук зуму з даними (resolveDataZoom)
            // зондує тайл-сервер послідовно і на кожен шар може витратити
            // десятки секунд, якщо сервер відповідає повільно.
            File imgScheme = null, imgInfraAnnotated = null;
            if (layers.contains("SCHEME")) {
                logger.info("Generating SCHEME map image");
                imgScheme = within(budget.forMap(), "SCHEME map", null,
                        () -> mapService.generate(lat, lon, "SCHEME", boundaries, tempDir + "scheme.png", plotInfo));
                if (imgScheme != null) {
                    imgInfraAnnotated = InfraAnnotator.annotate(
                            imgScheme, lat, lon, infraDetails, tempDir + "infra_annotated.png");
                }
            }

            File imgTerrain = null;
            if (layers.contains("TERRAIN")) {
                logger.info("Generating TERRAIN map image");
                imgTerrain = within(budget.forMap(), "TERRAIN map", null,
                        () -> mapService.generate(lat, lon, "TERRAIN", boundaries, tempDir + "terrain.png", plotInfo));
            }

            File imgDem = null;
            if (layers.contains("DEM")) {
                logger.info("Generating DEM map image");
                imgDem = within(budget.forMap(), "DEM map", null,
                        () -> mapService.generate(lat, lon, "DEM", boundaries, tempDir + "dem.png", plotInfo));
            }

            File imgNdvi = null;
            if (layers.contains("NDVI")) {
                logger.info("Generating NDVI map image");
                imgNdvi = within(budget.forMap(), "NDVI map", null,
                        () -> mapService.generate(lat, lon, "NDVI", boundaries, tempDir + "ndvi.png", plotInfo));
            }

            File imgSatellite = null;
            if (layers.contains("SATELLITE")) {
                logger.info("Generating SATELLITE map image");
                imgSatellite = within(budget.forMap(), "SATELLITE map", null,
                        () -> mapService.generate(lat, lon, "SATELLITE", boundaries, tempDir + "satellite.png", plotInfo));
            }

            File imgSlope = null;
            if (layers.contains("SLOPE")) {
                logger.info("Generating SLOPE map image");
                imgSlope = within(budget.forMap(), "SLOPE map", null,
                        () -> mapService.generate(lat, lon, "SLOPE", boundaries, tempDir + "slope.png", plotInfo));
            }

            // awaitAi віддає null, якщо AI вимкнений, шар не обраний або
            // аналіз не вклався в бюджет. putIfAbsent нижче підставляє
            // заглушку і на відсутній ключ, і на null-значення.
            aiAnalyses.put("INFRASTRUCTURE", awaitAi(infraF, budget, "INFRASTRUCTURE"));
            aiAnalyses.put("TERRAIN", awaitAi(terrainF, budget, "TERRAIN"));
            aiAnalyses.put("DEM", awaitAi(demF, budget, "DEM"));
            aiAnalyses.put("NDVI", awaitAi(ndviF, budget, "NDVI"));
            aiAnalyses.put("RETROSPECTIVE", awaitAi(satF, budget, "RETROSPECTIVE"));
            aiAnalyses.put("SLOPE", awaitAi(slopeF, budget, "SLOPE"));

            File img3d = LandParcel3dImageRenderer.generate(boundaries, elevation, 1100, 660, tempDir + "model3d.png");

            for (String key : new String[]{"INFRASTRUCTURE", "TERRAIN", "DEM", "NDVI", "RETROSPECTIVE", "SLOPE"}) {
                aiAnalyses.putIfAbsent(key, "Дані наразі недоступні.");
            }

            // Phase 3: assemble PDF
            logger.info("Assembling PDF report");
            String pdfPath = FileUtil.generateReportPath(req.getTitle() != null ? req.getTitle() : "Звіт");
            pdfService.generateReportExtended(
                    pdfPath,
                    req.getTitle(), req.getAreaHa(),
                    req.getPriceUah(), req.getPriceUsd(),
                    elevation, suitability,
                    boundaries,
                    imgScheme, imgTerrain, imgDem,
                    imgNdvi, imgSatellite, img3d,
                    imgSlope, weatherChart, imgInfraAnnotated,
                    aiAnalyses, climateData, infraDetails,
                    dayLength, country, geoAddress,
                    poiData, cornerElevations, annualChart, weights);

            byte[] pdf = Files.readAllBytes(Paths.get(pdfPath));
            return new ReportResult(pdf, suitability, countPages(pdf),
                    SuitabilityCalculator.coverage(elevation, infraDetails, climateData, weights));

        } finally {
            deleteDir(new File(tempDir));
        }
    }

    private static int countPages(byte[] pdf) {
        PdfReader reader = null;
        try {
            reader = new PdfReader(pdf);
            return reader.getNumberOfPages();
        } catch (Exception e) {
            logger.warn("Не вдалося порахувати сторінки звіту: {}", e.getMessage());
            return -1;
        } finally {
            if (reader != null) reader.close();
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private Coordinate performSearch(String input) throws Exception {
        if (input.contains(",") && input.contains(";")) {
            return parseManualPoints(input);
        }
        if (input.matches("\\d{10}:\\d{2}:\\d{3}:\\d{4}")) {
            return cadastreApiService.getPlotByCadastralNumber(input);
        }
        return geoApiService.getCoordinates(input);
    }

    private Coordinate parseManualPoints(String input) {
        try {
            List<Coordinate> points = new ArrayList<>();
            double sumLat = 0, sumLon = 0;
            for (String pair : input.split(";")) {
                String[] parts = pair.trim().split(",");
                if (parts.length == 2) {
                    double lat = Double.parseDouble(parts[0].trim());
                    double lon = Double.parseDouble(parts[1].trim());
                    points.add(new Coordinate(lat, lon));
                    sumLat += lat;
                    sumLon += lon;
                }
            }
            if (points.size() < 3) return null;
            Coordinate center = new Coordinate(sumLat / points.size(), sumLon / points.size(), null);
            center.setBoundaries(points);
            return center;
        } catch (Exception e) {
            logger.warn("Manual coordinate parse error: {}", e.getMessage());
            return null;
        }
    }

    private List<Coordinate> resolveBoundaries(Coordinate c) {
        if (c.getBoundaries() != null && !c.getBoundaries().isEmpty()) return c.getBoundaries();
        if (c.getGeoJson() != null) return parseGeoJson(c.getGeoJson());
        double d = 0.0006;
        double lat = c.getLatitude(), lon = c.getLongitude();
        return List.of(
                new Coordinate(lat + d, lon - d),
                new Coordinate(lat + d, lon + d),
                new Coordinate(lat - d, lon + d),
                new Coordinate(lat - d, lon - d));
    }

    private List<Coordinate> parseGeoJson(String geoJson) {
        List<Coordinate> coords = new ArrayList<>();
        try {
            if (geoJson.contains("\"coordinates\":[[[")) {
                String raw = geoJson.split("\\[\\[\\[")[1].split("\\]\\]\\]")[0];
                for (String p : raw.split("\\],\\[")) {
                    String[] pts = p.replace("[", "").replace("]", "").split(",");
                    coords.add(new Coordinate(Double.parseDouble(pts[1]), Double.parseDouble(pts[0])));
                }
            }
        } catch (Exception e) {
            logger.debug("GeoJSON parse error: {}", e.getMessage());
        }
        return coords;
    }

    private double computeArea(Coordinate coordinate, List<Coordinate> boundaries) {
        if (boundaries != null && !boundaries.isEmpty()) {
            return GeoAnalysisUtil.calculateAreaFromCoordinates(boundaries);
        }
        if (coordinate.getGeoJson() != null) {
            return GeoAnalysisUtil.calculateAreaFromGeoJson(coordinate.getGeoJson());
        }
        return 0.0;
    }

    private List<Coordinate> toCoordinates(List<SearchResponse.LatLon> list) {
        if (list == null) return List.of();
        return list.stream()
                .map(ll -> new Coordinate(ll.lat, ll.lon))
                .collect(Collectors.toList());
    }

    private double[] fetchCornerElevations(List<Coordinate> boundaries) {
        if (boundaries == null || boundaries.size() < 3) return null;
        int n = boundaries.size();
        List<Coordinate> corners = List.of(
                boundaries.get(0),
                boundaries.get(n / 4),
                boundaries.get(n / 2),
                boundaries.get(3 * n / 4));
        try {
            return elevationApiService.getMultipleElevations(corners);
        } catch (Exception e) {
            logger.warn("Corner elevations fetch failed: {}", e.getMessage());
            return null;
        }
    }

    private void deleteDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) deleteDir(f);
                else f.delete();
            }
        }
        dir.delete();
    }
}
