package ua.edu.university.web.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import ua.edu.university.model.Coordinate;
import ua.edu.university.util.Elevation;
import ua.edu.university.util.MapHtmlBuilder;
import ua.edu.university.util.SuitabilityWeights;
import ua.edu.university.web.dto.ReportRequest;
import ua.edu.university.web.dto.SearchRequest;
import ua.edu.university.web.dto.SearchResponse;
import ua.edu.university.web.service.WebReportService;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
public class LandAnalysisController {
    private static final Logger logger = LoggerFactory.getLogger(LandAnalysisController.class);

    @Value("${AI_ACCESS_PASSWORD:}")
    private String aiAccessPassword;

    private final WebReportService reportService;

    public LandAnalysisController(WebReportService reportService) {
        this.reportService = reportService;
    }

    /**
     * Шукає земельну ділянку за адресою, кадастровим номером або ручними координатами.
     * Повертає всі дані для відображення на карті та генерації звіту.
     */
    @PostMapping("/search")
    public ResponseEntity<SearchResponse> search(@RequestBody SearchRequest request) {
        if (request.getQuery() == null || request.getQuery().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        try {
            SearchResponse result = reportService.search(request.getQuery());
            if (result == null) return ResponseEntity.notFound().build();
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            logger.error("Search failed for '{}': {}", request.getQuery(), e.getMessage());
            return ResponseEntity.internalServerError().build();
        }
    }

    /**
     * Повертає HTML-сторінку з інтерактивною Leaflet-картою.
     * Фронтенд може вставити цей HTML у <iframe> або відкрити в окремому вікні.
     */
    @PostMapping(value = "/map", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> getMap(@RequestBody SearchResponse data) {
        try {
            List<Coordinate> boundaries = null;
            if (data.getBoundaries() != null) {
                boundaries = data.getBoundaries().stream()
                        .map(ll -> new Coordinate(ll.lat, ll.lon))
                        .collect(Collectors.toList());
            }

            double uah = parsePriceNumber(data.getPriceUah());
            double usd = parsePriceNumber(data.getPriceUsd());

            String html = MapHtmlBuilder.build(
                    data.getLat(), data.getLon(), 16,
                    data.getGeoJson(), boundaries, data.getAreaSqM(), data.getPerimeterM(),
                    uah, usd, data.getRate(),
                    data.getElevation() != null ? data.getElevation() : Elevation.UNKNOWN,
                    data.getSuitability());

            return ResponseEntity.ok(html);
        } catch (Exception e) {
            logger.error("Map build failed: {}", e.getMessage());
            return ResponseEntity.internalServerError().build();
        }
    }

    /**
     * Генерує PDF-звіт і повертає його як файл для завантаження.
     * Запит може тривати 30–90 секунд залежно від кількості шарів та AI аналізу.
     */
    @PostMapping(value = "/report", produces = "application/pdf")
    public ResponseEntity<byte[]> generateReport(@RequestBody ReportRequest request) {
        if (request.getLat() == 0 && request.getLon() == 0) {
            return ResponseEntity.badRequest().build();
        }
        SuitabilityWeights weights;
        try {
            weights = request.getWeights() == null
                    ? SuitabilityWeights.STANDARD
                    : SuitabilityWeights.of(request.getWeights());
        } catch (IllegalArgumentException e) {
            logger.warn("Некоректні ваги чинників: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
        if (request.isAiEnabled()) {
            if (aiAccessPassword.isBlank() || !aiAccessPassword.equals(request.getAiPassword())) {
                logger.warn("AI access denied: wrong password");
                return ResponseEntity.status(401).build();
            }
        }
        try {
            logger.info("Report generation started: lat={}, lon={}, layers={}, weights={}",
                    request.getLat(), request.getLon(), request.getLayers(), weights.describe());
            WebReportService.ReportResult report = reportService.generateReport(request, weights);
            String filename = "LandReport_" + System.currentTimeMillis() + ".pdf";
            // Для панелі «Готові звіти»: КП, профіль і обсяг без розбору PDF у браузері.
            // Читати їх фронтенду дозволяє exposedHeaders у WebConfig.
            ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                    .header("X-Suitability", String.format(Locale.US, "%.2f", report.suitability()))
                    .header("X-Weights-Profile", weights.profileId());
            if (report.pages() > 0) {
                response.header("X-Report-Pages", String.valueOf(report.pages()));
            }
            return response.contentType(MediaType.APPLICATION_PDF).body(report.pdf());
        } catch (Exception e) {
            logger.error("Report generation failed: {}", e.getMessage(), e);
            return ResponseEntity.internalServerError().build();
        }
    }

    /**
     * Профілі ваг чинників КП для панелі «Ваги чинників». Список живе лише тут,
     * щоб фронтенд і звіт не розійшлися в назвах чи значеннях.
     */
    @GetMapping("/weight-presets")
    public List<SuitabilityWeights.Preset> weightPresets() {
        return SuitabilityWeights.PRESETS;
    }

    /**
     * Health-check: перевіряє що сервер живий.
     */
    @GetMapping("/health")
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("{\"status\":\"UP\"}");
    }

    private double parsePriceNumber(String price) {
        if (price == null) return 0;
        try {
            return Double.parseDouble(price.replaceAll("[^0-9.]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
