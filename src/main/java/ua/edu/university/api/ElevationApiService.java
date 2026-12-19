package ua.edu.university.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ua.edu.university.model.Coordinate;
import ua.edu.university.util.ConfigManager;
import ua.edu.university.util.Elevation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Висота над рівнем моря з AWS Terrain Tiles (формат terrarium).
 * <p>
 * Раніше висоти давав Open-Elevation, але його публічний сервер віддає растр
 * із кроком близько 250 м: для ділянки 100 м усі кути отримували одне й те саме
 * значення, і перепад та ухил у звіті для невеликих ділянок виходили нульовими.
 * Terrain Tiles на зумі 15 — близько 3 м на піксель (вихідні дані SRTM ~30 м,
 * інтерпольовані); у межах тієї ж ділянки видно перепад 5,4 м.
 * <p>
 * Ті самі тайли й ту саму білінійну вибірку використовує 3D-модель у браузері
 * (dem.js), тож висота центру в картці збігається з висотою на 3D-моделі.
 */
public class ElevationApiService extends BaseApiService {
    private static final Logger logger = LoggerFactory.getLogger(ElevationApiService.class);

    /** Зум тайлів висот; має збігатися з DEM_ZOOM у dem.js фронтенду. */
    static final int ZOOM = 15;
    private static final int TILE = 256;
    private static final String DEFAULT_TILE_URL =
            "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png";

    private static final int MAX_RETRIES = 2;
    private static final int RETRY_DELAY_MS = 1000;

    /**
     * Розкодовані тайли. Центр і кути ділянки майже завжди лежать в одному-двох
     * тайлах, тож повторні запити того самого звіту мережу не чіпають.
     */
    private static final Map<String, float[]> CACHE = new ConcurrentHashMap<>();
    private static final int CACHE_LIMIT = 64;

    /** Демон, щоб пул ніколи не тримав JVM десктопної версії від виходу. */
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "elevation-fetch");
        t.setDaemon(true);
        return t;
    });

    /**
     * Точки незалежні одна від одної, а послідовний обхід ставив кілька
     * запитів підряд на критичний шлях генерації звіту.
     *
     * @return висоти в порядку точок; невиміряна точка — {@link Elevation#UNKNOWN}.
     *         Споживачі беруть лише виміряні кути ({@link Elevation#knownOnly})
     *         і не показують перепад та ухил, якщо їх менше двох
     */
    public double[] getMultipleElevations(List<Coordinate> points) {
        List<CompletableFuture<Double>> futures = points.stream()
                .map(p -> CompletableFuture.supplyAsync(
                        () -> getElevation(p.getLatitude(), p.getLongitude()), POOL))
                .toList();

        double[] result = new double[points.size()];
        for (int i = 0; i < points.size(); i++) {
            // getElevation сам ловить усі помилки, тож join не кине.
            result[i] = futures.get(i).join();
        }
        return result;
    }

    /**
     * Висота в точці: білінійна інтерполяція чотирьох сусідніх пікселів тайлу.
     *
     * @return висота в метрах, або {@link Elevation#UNKNOWN}, якщо тайл не отримано
     */
    public double getElevation(double lat, double lon) {
        try {
            double size = (double) (1 << ZOOM) * TILE;
            double rad = Math.toRadians(lat);
            // Глобальні піксельні координати; −0,5 — значення пікселя належить його центру.
            double px = (lon + 180) / 360 * size - 0.5;
            double py = (1 - Math.log(Math.tan(rad) + 1 / Math.cos(rad)) / Math.PI) / 2 * size - 0.5;
            int x0 = (int) Math.floor(px);
            int y0 = (int) Math.floor(py);
            double tx = px - x0;
            double ty = py - y0;
            double top = pixel(x0, y0) * (1 - tx) + pixel(x0 + 1, y0) * tx;
            double bottom = pixel(x0, y0 + 1) * (1 - tx) + pixel(x0 + 1, y0 + 1) * tx;
            double h = top * (1 - ty) + bottom * ty;
            if (!Elevation.isKnown(h)) {
                logger.warn("Висота ({}, {}): піксель DEM без даних", lat, lon);
                return Elevation.UNKNOWN;
            }
            logger.debug("Висота ({}, {}): {} м", lat, lon, h);
            return h;
        } catch (Exception e) {
            logger.error("Висоту не виміряно ({}, {}): {}", lat, lon, e.getMessage());
            return Elevation.UNKNOWN;
        }
    }

    private double pixel(int gx, int gy) throws Exception {
        float[] tile = tile(Math.floorDiv(gx, TILE), Math.floorDiv(gy, TILE));
        return tile[Math.floorMod(gy, TILE) * TILE + Math.floorMod(gx, TILE)];
    }

    private float[] tile(int x, int y) throws Exception {
        String key = ZOOM + "/" + x + "/" + y;
        float[] cached = CACHE.get(key);
        if (cached != null) return cached;
        float[] decoded = fetchTile(x, y);
        if (CACHE.size() >= CACHE_LIMIT) CACHE.clear();
        CACHE.put(key, decoded);
        return decoded;
    }

    /** Висота закодована в кольорі пікселя: h = R·256 + G + B/256 − 32768. */
    private float[] fetchTile(int x, int y) throws Exception {
        String template = ConfigManager.getProperty("api.elevation.tiles.url");
        if (template == null || template.isBlank()) template = DEFAULT_TILE_URL;
        String url = template.replace("{z}", String.valueOf(ZOOM))
                .replace("{x}", String.valueOf(x))
                .replace("{y}", String.valueOf(y));

        Exception last = null;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(sendGetBytes(url)));
                if (image == null) throw new IllegalStateException("тайл висот не розпізнано як PNG");
                float[] heights = new float[TILE * TILE];
                for (int py = 0; py < TILE; py++) {
                    for (int px = 0; px < TILE; px++) {
                        int rgb = image.getRGB(px, py);
                        int r = (rgb >> 16) & 0xff;
                        int g = (rgb >> 8) & 0xff;
                        int b = rgb & 0xff;
                        double h = r * 256 + g + b / 256.0 - 32768;
                        // Піксель без даних → NaN: білінійна інтерполяція з
                        // ним теж дасть NaN, і висота стане невідомою.
                        heights[py * TILE + px] = Elevation.isPlausible(h) ? (float) h : Float.NaN;
                    }
                }
                return heights;
            } catch (Exception e) {
                last = e;
                logger.warn("Тайл висот {}: спроба {}/{} невдала: {}", url, attempt, MAX_RETRIES, e.getMessage());
                if (attempt < MAX_RETRIES) {
                    try {
                        Thread.sleep(RETRY_DELAY_MS);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw ie;
                    }
                }
            }
        }
        throw last;
    }
}
