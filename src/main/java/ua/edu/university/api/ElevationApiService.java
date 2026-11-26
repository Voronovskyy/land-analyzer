package ua.edu.university.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ua.edu.university.model.Coordinate;
import ua.edu.university.util.ConfigManager;
import ua.edu.university.util.Elevation;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Сервіс для отримання даних про висоту над рівнем моря (Digital Elevation Model).
 * Використовує Open-Elevation API для PhD модуля геоморфологічного аналізу.
 */
public class ElevationApiService extends BaseApiService {
    private static final Logger logger = LoggerFactory.getLogger(ElevationApiService.class);

    /**
     * Було 5 спроб по 3 с: разом із відсутнім таймаутом на запиті (див.
     * BaseApiService) це робило один невдалий замір висоти практично
     * безкінечним. Запит до open-elevation при здоровому сервісі
     * відповідає за пів секунди, тож трьох спроб поспіль він не вартий.
     */
    private static final int MAX_RETRIES = 2;
    private static final int RETRY_DELAY_MS = 1000;

    /** Демон, щоб пул ніколи не тримав JVM десктопної версії від виходу. */
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "elevation-fetch");
        t.setDaemon(true);
        return t;
    });

    /**
     * Точки незалежні одна від одної, а послідовний обхід ставив чотири
     * запити з ретраями підряд на критичний шлях генерації звіту.
     *
     * @return висоти в порядку точок, або null, якщо хоч одну не виміряно:
     *         перепад і ухил з неповного набору кутів вийшли б заниженими,
     *         а звіт подав би їх як виміряні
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
            if (!Elevation.isKnown(result[i])) return null;
        }
        return result;
    }

    /** @return висота в метрах, або {@link Elevation#UNKNOWN}, якщо сервіс не відповів */
    public double getElevation(double lat, double lon) {
        String baseUrl = ConfigManager.getProperty("api.elevation.url");
        String url = baseUrl + lat + "," + lon;

        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                logger.info("Запит висоти для координат: {}, {} (спроба {}/{})", lat, lon, attempt, MAX_RETRIES);

                String response = sendGetRequest(url);
                if (response == null || response.isEmpty()) {
                    throw new Exception("Порожня відповідь від сервера висот");
                }

                JsonObject json = JsonParser.parseString(response).getAsJsonObject();
                JsonArray results = json.getAsJsonArray("results");

                if (results != null && !results.isEmpty()) {
                    JsonObject firstResult = results.get(0).getAsJsonObject();
                    if (firstResult.has("elevation")) {
                        double elevation = firstResult.get("elevation").getAsDouble();
                        logger.debug("Отримана висота: {} м", elevation);
                        return elevation;
                    }
                }

                throw new Exception("Поле 'elevation' відсутнє у відповіді");
            } catch (Exception e) {
                logger.warn("Спроба {}/{} невдала: {}", attempt, MAX_RETRIES, e.getMessage());
                if (attempt < MAX_RETRIES) {
                    try {
                        Thread.sleep(RETRY_DELAY_MS);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }

        // Раніше тут поверталось api.elevation.default (250 м), і звіт подавав
        // його як виміряну висоту — з найкращою оцінкою рельєфу в КП.
        logger.error("Всі {} спроби отримати висоту невдалі — висоту не виміряно", MAX_RETRIES);
        return Elevation.UNKNOWN;
    }
}
