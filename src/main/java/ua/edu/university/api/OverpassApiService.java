package ua.edu.university.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ua.edu.university.util.ConfigManager;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Сервіс просторового аналізу інфраструктури навколо ділянки (OSM Overpass).
 * <p>
 * Виправлення: лінії ЛЕП — це way["power"~"line|cable|minor_line"], а не node.
 * Додано: дороги, відстань до найближчого об'єкта кожного типу, назви водойм.
 */
public class OverpassApiService extends BaseApiService {

    private static final Logger logger = LoggerFactory.getLogger(OverpassApiService.class);

    /** Запас, якщо ключа немає в конфігу. */
    private static final String DEFAULT_OVERPASS_URL = "https://overpass-api.de/api/interpreter?data=";

    private static final int RADIUS_POWER = 500;
    private static final int RADIUS_WATER = 1500;
    private static final int RADIUS_ROAD = 1000;
    private static final int RADIUS_PROXIMITY = 100;

    private static final int RADIUS_POI_AMENITY = 2000;
    private static final int RADIUS_POI_SHOP = 1500;
    private static final int RADIUS_POI_LEISURE = 1500;

    // Значення тегів POI тримаємо константами: ними фільтрується і запит, і
    // розбір спільної відповіді. Інакше у перелік POI потрапляли б об'єкти
    // інфраструктурних підзапитів — наприклад amenity=crematorium, який теж
    // має тег amenity.
    private static final String POI_AMENITIES = "school|hospital|pharmacy|clinic|kindergarten";
    private static final String POI_SHOPS = "supermarket|convenience";
    private static final String POI_LEISURE = "park|garden";

    /** Дані OSM змінюються днями, тож півгодини кешу нічим не ризикують. */
    private static final long CACHE_TTL_MS = 30 * 60 * 1000L;
    private static final int CACHE_MAX_ENTRIES = 200;

    private record CacheEntry(JsonObject root, long storedAt) {}

    private static final Map<String, CacheEntry> CACHE = new ConcurrentHashMap<>();

    /**
     * Порядок значимості водних ресурсів. drain сюди не входить навмисно:
     * дренажна канава — не водний ресурс, а скоріше ознака того, що
     * територію доводиться осушувати.
     */
    private static final List<String> WATER_RESOURCE_PRIORITY = List.of("river", "canal", "stream");

    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_DELAY_MS = 1500;
    /** Збій швидший за це — транзитний (502/429) і варто повторити. */
    private static final long FAST_FAILURE_MS = 5000;

    /**
     * Інфраструктурний запит до Overpass відповідає близько 36 с, тож
     * сервіс бере власну, довшу межу замість спільних 20 с.
     */
    public OverpassApiService() {
        super("api.overpass.timeout.seconds");
    }

    /** Хост виніс у конфіг, щоб перемкнути дзеркало без правки коду. */
    private static String overpassUrl() {
        String url = ConfigManager.getProperty("api.overpass.url");
        return url != null && !url.isBlank() ? url : DEFAULT_OVERPASS_URL;
    }

    /**
     * Інфраструктура і POI тягнуться ОДНИМ запитом. Публічний Overpass сам
     * повідомляє у тілі 502, що його чергу заповнено і для автоматизованого
     * використання треба власний інстанс — тож два окремих запити означали
     * два слоти в тій черзі, і POI-запит через це стабільно не вкладався в
     * таймаут. Відповідь кешується, тому другий публічний метод мережу вже
     * не торкає.
     */
    private String buildCombinedQuery(double lat, double lon) {
        // Квадрат навколо ділянки з півстороною RADIUS_WATER — межа, до якої
        // обрізається геометрія членів relation (див. нижче).
        double dLat = RADIUS_WATER / 111_320.0;
        double dLon = RADIUS_WATER / (111_320.0 * Math.cos(Math.toRadians(lat)));
        return String.format(Locale.US,
                "[out:json][timeout:40];" +
                        "(" +
                        "  way[\"power\"~\"line|cable|minor_line\"](around:%d,%f,%f);" +
                        "  node[\"power\"~\"tower|pole\"](around:%d,%f,%f);" +
                        "  way[\"waterway\"~\"river|stream|canal|drain\"](around:%d,%f,%f);" +
                        "  way[\"highway\"~\"trunk|primary|secondary|tertiary|residential\"](around:%d,%f,%f);" +
                        "  node[\"amenity\"~\"grave_yard|crematorium\"](around:%d,%f,%f);" +
                        "  way[\"landuse\"~\"cemetery|grave_yard\"](around:%d,%f,%f);" +
                        "  way[\"landuse\"=\"industrial\"](around:%d,%f,%f);" +
                        "  node[\"railway\"=\"station\"](around:%d,%f,%f);" +
                        "  node[\"public_transport\"=\"station\"](around:%d,%f,%f);" +
                        "  node[\"amenity\"~\"%s\"](around:%d,%f,%f);" +
                        "  node[\"shop\"~\"%s\"](around:%d,%f,%f);" +
                        "  node[\"leisure\"~\"%s\"](around:%d,%f,%f);" +
                        ");" +
                        "out geom tags;" +
                        // Relation (річка з кількох way) окремо: «out geom tags»
                        // не виводить її членів, лишаючи самі bounds, і відстань
                        // рахувалась до центру прямокутника всієї річки (~17 км
                        // для Зубри біля вул. Угорської). Тут члени йдуть із
                        // геометрією, обрізаною до квадрата навколо ділянки.
                        "relation[\"waterway\"~\"river|stream|canal\"](around:%d,%f,%f);" +
                        "out geom(%f,%f,%f,%f);",
                RADIUS_POWER, lat, lon,
                RADIUS_POWER, lat, lon,
                RADIUS_WATER, lat, lon,
                RADIUS_ROAD, lat, lon,
                RADIUS_PROXIMITY, lat, lon,
                RADIUS_PROXIMITY, lat, lon,
                RADIUS_PROXIMITY, lat, lon,
                RADIUS_PROXIMITY, lat, lon,
                RADIUS_PROXIMITY, lat, lon,
                POI_AMENITIES, RADIUS_POI_AMENITY, lat, lon,
                POI_SHOPS, RADIUS_POI_SHOP, lat, lon,
                POI_LEISURE, RADIUS_POI_LEISURE, lat, lon,
                RADIUS_WATER, lat, lon,
                lat - dLat, lon - dLon, lat + dLat, lon + dLon);
    }

    /**
     * Повертає розібрану відповідь Overpass, перевикористовуючи щойно
     * отриману. Ключ — координати, округлені до 4 знаків (~11 м): повторна
     * генерація звіту для тієї ж ділянки сервера вже не торкається, а
     * сусідні ділянки не ризикують отримати відповідь, зібрану навколо
     * іншої точки.
     */
    private JsonObject fetchCombined(double lat, double lon) throws Exception {
        String key = String.format(Locale.US, "%.4f,%.4f", lat, lon);
        long now = System.currentTimeMillis();

        CacheEntry cached = CACHE.get(key);
        if (cached != null && now - cached.storedAt() < CACHE_TTL_MS) {
            logger.info("Overpass: відповідь з кешу для {}", key);
            return cached.root();
        }

        JsonObject root = JsonParser.parseString(query(buildCombinedQuery(lat, lon))).getAsJsonObject();
        if (CACHE.size() >= CACHE_MAX_ENTRIES) {
            CACHE.entrySet().removeIf(e -> now - e.getValue().storedAt() >= CACHE_TTL_MS);
            if (CACHE.size() >= CACHE_MAX_ENTRIES) CACHE.clear();
        }
        CACHE.put(key, new CacheEntry(root, now));
        return root;
    }

    public JsonObject getInfrastructureDetails(double lat, double lon) {
        try {
            return processElements(fetchCombined(lat, lon), lat, lon);
        } catch (Exception e) {
            // Раніше тут повертався fallbackResult() з road_nearby=false,
            // power_nearby=false, water_nearby=false — і звіт подавав збій
            // API як виміряну відсутність об'єктів: «доріг у радіусі 1000 м
            // не виявлено», разом зі зниженою оцінкою придатності ділянки.
            // null означає «даних немає»: усі споживачі це обробляють, а
            // SuitabilityCalculator враховує такі чинники нейтрально.
            logger.error("Overpass API недоступний, інфраструктурні дані відсутні: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Публічний Overpass під навантаженням віддає 502/429, і раніше будь-який
     * такий збій одразу ставав порожнім результатом. Повторюємо лише швидкі
     * збої: вони коштують копійки, тоді як повільний збій означає
     * перевантажений сервер — повтор у бюджет кроку все одно не влізе
     * (report.budget.per.call.seconds) і лише з'їсть його.
     */
    private String query(String overpassQl) throws Exception {
        String encoded = URLEncoder.encode(overpassQl, StandardCharsets.UTF_8);
        Exception last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            long started = System.currentTimeMillis();
            try {
                return sendGetRequest(overpassUrl() + encoded);
            } catch (Exception e) {
                last = e;
                long spent = System.currentTimeMillis() - started;
                logger.warn("Overpass: спроба {}/{} невдала за {} мс: {}",
                        attempt, MAX_ATTEMPTS, spent, e.getMessage());
                if (attempt == MAX_ATTEMPTS || spent >= FAST_FAILURE_MS) break;
                Thread.sleep(RETRY_DELAY_MS * attempt);
            }
        }
        throw last;
    }

    // ─── Обробка відповіді ────────────────────────────────────────────────
    private JsonObject processElements(JsonObject root, double refLat, double refLon) {
        JsonArray elements = root.has("elements") ? root.getAsJsonArray("elements") : new JsonArray();

        double minRoadDist = Double.MAX_VALUE;
        double minPowerDist = Double.MAX_VALUE;
        double nearestRoadLat = 0;
        double nearestRoadLon = 0;
        boolean hasPower = false;
        boolean hasCemetery = false;
        boolean hasIndustrial = false;
        boolean hasStation = false;
        String roadType = "";
        // Найближчий об'єкт окремо по кожному типу waterway. Раніше тут був
        // один глобальний найближчий, через що дренажна канава за 900 м
        // повністю витісняла зі звіту річку за 1200 м.
        Map<String, Double> waterDistByType = new HashMap<>();
        Map<String, String> waterNameByType = new HashMap<>();

        for (int i = 0; i < elements.size(); i++) {
            JsonObject el = elements.get(i).getAsJsonObject();
            JsonObject tags = el.has("tags") ? el.getAsJsonObject("tags") : new JsonObject();
            double dist = extractDistance(el, refLat, refLon);

            // ── Електромережі ──
            if (tags.has("power")) {
                String powerVal = tags.get("power").getAsString();
                if (powerVal.matches("line|cable|minor_line|tower|pole")) {
                    hasPower = true;
                    // Відстань рахуємо так само, як для дороги: геометрія
                    // вже є у цій самій відповіді, а поле досі віддавалось
                    // прошитою «-1», тобто ЛЕП була єдиним об'єктом без
                    // відстані у звіті.
                    if (dist < minPowerDist) minPowerDist = dist;
                }
            }

            // ── Водні об'єкти — найближчий по кожному типу ──
            if (tags.has("waterway")) {
                String wt = tags.get("waterway").getAsString();
                Double prev = waterDistByType.get(wt);
                if (prev == null || dist < prev) {
                    waterDistByType.put(wt, dist);
                    waterNameByType.put(wt, tags.has("name") ? tags.get("name").getAsString() : "");
                }
            }

            // ── Дороги — лише найближча (шукаємо ближчий вузол геометрії) ──
            if (tags.has("highway")) {
                String hw = tags.get("highway").getAsString();
                if (hw.matches("trunk|primary|secondary|tertiary|residential")) {
                    double[] closest = closestPoint(el, refLat, refLon);
                    if (closest[2] < minRoadDist) {
                        minRoadDist = closest[2];
                        roadType = hw;
                        nearestRoadLat = closest[0];
                        nearestRoadLon = closest[1];
                    }
                }
            }

            // ── Об'єкти у радіусі 100 м ──
            if (dist <= RADIUS_PROXIMITY) {
                if (tags.has("amenity") && tags.get("amenity").getAsString().matches("grave_yard|crematorium"))
                    hasCemetery = true;
                if (tags.has("landuse") && tags.get("landuse").getAsString().matches("cemetery|grave_yard"))
                    hasCemetery = true;
                if (tags.has("landuse") && "industrial".equals(tags.get("landuse").getAsString()))
                    hasIndustrial = true;
                if (tags.has("railway") && "station".equals(tags.get("railway").getAsString()))
                    hasStation = true;
                if (tags.has("public_transport") && "station".equals(tags.get("public_transport").getAsString()))
                    hasStation = true;
            }
        }

        // Водний ресурс вибираємо за значимістю типу, а не за близькістю:
        // річка цінніша для ділянки за ручай, а дренаж не є ресурсом
        // узагалі і їде в окремі поля drain_*.
        String chosenType = null;
        for (String type : WATER_RESOURCE_PRIORITY) {
            if (waterDistByType.containsKey(type)) {
                chosenType = type;
                break;
            }
        }
        boolean hasWater = chosenType != null;
        double waterDist = hasWater ? waterDistByType.get(chosenType) : -1;
        String waterName = hasWater ? waterNameByType.get(chosenType) : "";
        Double drainDist = waterDistByType.get("drain");

        boolean hasRoad = minRoadDist < Double.MAX_VALUE;

        JsonObject result = new JsonObject();
        result.addProperty("power_nearby", hasPower);
        result.addProperty("power_distance_m",
                minPowerDist < Double.MAX_VALUE ? Math.round(minPowerDist) : -1);
        result.addProperty("water_nearby", hasWater);
        result.addProperty("water_count", 1);
        // −1 — «відстань невідома»: об'єкт знайдено, але жодної його
        // координати у відповіді немає. Math.round(Double.MAX_VALUE) дав би
        // Long.MAX_VALUE, і оцінка вважала б воду дуже далекою.
        result.addProperty("water_distance_m", knownDistance(waterDist));
        result.addProperty("water_name", waterName);
        result.addProperty("water_type", hasWater ? localizeWaterType(chosenType) : "");
        // Нелокалізований тип — щоб оцінка не порівнювала українські рядки.
        result.addProperty("water_type_raw", hasWater ? chosenType : "");
        result.addProperty("drain_nearby", drainDist != null);
        result.addProperty("drain_distance_m", drainDist != null ? knownDistance(drainDist) : -1);
        result.addProperty("road_nearby", hasRoad);
        result.addProperty("road_count", 1);
        result.addProperty("road_distance_m", hasRoad ? Math.round(minRoadDist) : -1);
        result.addProperty("road_type", localizeRoadType(roadType));
        result.addProperty("road_lat", nearestRoadLat);
        result.addProperty("road_lon", nearestRoadLon);
        result.addProperty("cemetery_100m", hasCemetery);
        result.addProperty("industrial_100m", hasIndustrial);
        result.addProperty("station_100m", hasStation);
        result.addProperty("objects_count", elements.size());
        return result;
    }

    // ─── Відстань від елемента до точки (Haversine) ───────────────────────

    /** Метри, або −1, якщо відстань не обчислено (від'ємна чи Double.MAX_VALUE). */
    private static long knownDistance(double dist) {
        return dist >= 0 && dist < Double.MAX_VALUE ? Math.round(dist) : -1;
    }

    private double extractDistance(JsonObject el, double refLat, double refLon) {
        return closestPoint(el, refLat, refLon)[2];
    }

    /**
     * Повертає [lat, lon, distanceM] найближчої до refLat/refLon точки елемента.
     * Для way з geometry — перебирає всі вузли; для node — бере lat/lon напряму.
     */
    private double[] closestPoint(JsonObject el, double refLat, double refLon) {
        double[] best = {0, 0, Double.MAX_VALUE};
        try {
            // Way з повною геометрією — перебираємо всі вузли
            if (el.has("geometry")) {
                closestInGeometry(el.getAsJsonArray("geometry"), refLat, refLon, best);
            }
            // Relation (напр. річка, зібрана з кількох way) власного geometry
            // не має — геометрія лежить у членах. Без цього відстань лишалась
            // Double.MAX_VALUE і йшла у звіт як 9·10¹⁸ м.
            if (best[2] == Double.MAX_VALUE && el.has("members")) {
                JsonArray members = el.getAsJsonArray("members");
                for (int i = 0; i < members.size(); i++) {
                    JsonObject m = members.get(i).getAsJsonObject();
                    if (m.has("geometry")) {
                        closestInGeometry(m.getAsJsonArray("geometry"), refLat, refLon, best);
                    } else if (m.has("lat") && m.has("lon")) {
                        consider(m.get("lat").getAsDouble(), m.get("lon").getAsDouble(), refLat, refLon, best);
                    }
                }
            }
            if (best[2] < Double.MAX_VALUE) return best;

            // Node або center-координата. Центр bounds навмисно не беремо:
            // для протяжної річки він лежить за десятки кілометрів від
            // найближчого берега — краще чесне «відстань невідома» (−1).
            if (el.has("center")) {
                JsonObject c = el.getAsJsonObject("center");
                consider(c.get("lat").getAsDouble(), c.get("lon").getAsDouble(), refLat, refLon, best);
            } else if (el.has("lat") && el.has("lon")) {
                consider(el.get("lat").getAsDouble(), el.get("lon").getAsDouble(), refLat, refLon, best);
            }
            return best;
        } catch (Exception e) {
            return best;
        }
    }

    private void closestInGeometry(JsonArray geom, double refLat, double refLon, double[] best) {
        for (int i = 0; i < geom.size(); i++) {
            if (!geom.get(i).isJsonObject()) continue;  // Overpass віддає null для вузлів поза bbox
            JsonObject pt = geom.get(i).getAsJsonObject();
            if (!pt.has("lat") || !pt.has("lon")) continue;
            consider(pt.get("lat").getAsDouble(), pt.get("lon").getAsDouble(), refLat, refLon, best);
        }
    }

    private void consider(double lat, double lon, double refLat, double refLon, double[] best) {
        double d = haversine(refLat, refLon, lat, lon);
        if (d < best[2]) {
            best[0] = lat;
            best[1] = lon;
            best[2] = d;
        }
    }

    private double haversine(double lat1, double lon1, double lat2, double lon2) {
        double R = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    // ─── Локалізація типів ────────────────────────────────────────────────

    private String localizeWaterType(String type) {
        return switch (type) {
            case "river" -> "річка";
            case "stream" -> "струмок";
            case "canal" -> "канал";
            case "drain" -> "дренаж";
            default -> type;
        };
    }

    private String localizeRoadType(String type) {
        return switch (type) {
            case "trunk" -> "магістраль";
            case "primary" -> "1-й клас";
            case "secondary" -> "2-й клас";
            case "tertiary" -> "3-й клас";
            case "residential" -> "жилий масив";
            default -> type;
        };
    }

    // ─── POI в радіусі 2 км ──────────────────────────────────────────────────

    public JsonArray getNearbyPOIs(double lat, double lon) {
        try {
            // Та сама відповідь, що й для інфраструктури — з кешу, без
            // другого звернення до перевантаженої черги Overpass.
            JsonObject root = fetchCombined(lat, lon);
            JsonArray elements = root.has("elements") ? root.getAsJsonArray("elements") : new JsonArray();

            List<JsonObject> list = new ArrayList<>();
            for (int i = 0; i < elements.size(); i++) {
                JsonObject el = elements.get(i).getAsJsonObject();
                JsonObject tags = el.has("tags") ? el.getAsJsonObject("tags") : new JsonObject();
                if (!isPoi(tags)) continue;
                double dist = extractDistance(el, lat, lon);
                if (dist >= Double.MAX_VALUE) continue;

                String type = poiType(tags);
                // Раніше сюди підставлявся тип — у таблиці звіту виходило
                // «Магазин | Магазин» замість порожньої назви.
                String name = tags.has("name") ? tags.get("name").getAsString() : "без назви";
                if (name.length() > 30) name = name.substring(0, 28) + "…";

                JsonObject poi = new JsonObject();
                poi.addProperty("type", type);
                poi.addProperty("name", name);
                poi.addProperty("dist", Math.round(dist));
                list.add(poi);
            }
            list.sort(Comparator.comparingLong(o -> o.getAsJsonPrimitive("dist").getAsLong()));

            JsonArray result = new JsonArray();
            for (int i = 0; i < Math.min(5, list.size()); i++) result.add(list.get(i));
            return result;
        } catch (Exception e) {
            // null, а не порожній масив: інакше збій ішов у звіт і в AI-промт
            // як «у радіусі 2 км нічого не виявлено».
            logger.error("getNearbyPOIs error: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Спільна відповідь містить і об'єкти інфраструктурних підзапитів, тож
     * у перелік POI беремо лише ті значення тегів, які ми справді питали.
     * Без цієї перевірки amenity=crematorium з санітарного підзапиту
     * потрапляв би до POI як «Заклад».
     */
    private boolean isPoi(JsonObject tags) {
        return tagMatches(tags, "amenity", POI_AMENITIES)
                || tagMatches(tags, "shop", POI_SHOPS)
                || tagMatches(tags, "leisure", POI_LEISURE);
    }

    private boolean tagMatches(JsonObject tags, String key, String alternatives) {
        return tags.has(key) && tags.get(key).getAsString().matches(alternatives);
    }

    private String poiType(JsonObject tags) {
        if (tags.has("amenity")) return switch (tags.get("amenity").getAsString()) {
            case "school" -> "Школа";
            case "hospital" -> "Лікарня";
            case "pharmacy" -> "Аптека";
            case "clinic" -> "Клініка";
            case "kindergarten" -> "Дитсадок";
            default -> "Заклад";
        };
        if (tags.has("shop")) return "Магазин";
        if (tags.has("leisure")) return switch (tags.get("leisure").getAsString()) {
            case "park" -> "Парк";
            case "garden" -> "Сад";
            default -> "Рекреація";
        };
        return "Об'єкт";
    }

}
