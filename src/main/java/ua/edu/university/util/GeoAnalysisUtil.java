package ua.edu.university.util;

import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.io.geojson.GeoJsonReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ua.edu.university.model.Coordinate;

import java.util.List;

/**
 * Площа земельних ділянок на еліпсоїді WGS84.
 * <p>
 * Раніше площу рахували п'ять різних шматків коду на трьох моделях Землі
 * (куля 6371 км на бекенді, куля 6378 км у turf.area, 3D та режимі
 * малювання), і та сама ділянка мала 1,0061 га в картці та 1,0083 га у
 * спливному вікні карти. Тепер усі беруть площу звідси (або з тієї самої
 * формули у geo.js фронтенду), а модель — еліпсоїд, як у кадастрі.
 * <p>
 * Метод: рівновелика циліндрична проєкція на еліпсоїді (Snyder, «Map
 * Projections — A Working Manual», 1987, формули 3-12 і 10-15):
 * x = a·λ, y = a·q(φ)/2, де q — автальна функція широти. Проєкція зберігає
 * площі точно, тож формула Гаусса в цих координатах дає площу на еліпсоїді.
 * Звірено з GeographicLib (Karney): для ділянок до десятків гектарів
 * розбіжність менша за 0,01 %.
 */
public class GeoAnalysisUtil {
    private static final Logger logger = LoggerFactory.getLogger(GeoAnalysisUtil.class);

    private static final double WGS84_A = 6378137.0;
    private static final double WGS84_F = 1 / 298.257223563;
    private static final double WGS84_E2 = WGS84_F * (2 - WGS84_F);
    private static final double WGS84_E = Math.sqrt(WGS84_E2);

    /**
     * Площа ділянки з GeoJSON (Polygon або MultiPolygon, з отворами).
     *
     * @return площа в квадратних метрах; 0, якщо геометрію не прочитано
     */
    public static double calculateAreaFromGeoJson(String geoJson) {
        if (geoJson == null || geoJson.isEmpty()) {
            return 0;
        }
        try {
            Geometry geometry = new GeoJsonReader().read(geoJson);
            double area = 0;
            for (int i = 0; i < geometry.getNumGeometries(); i++) {
                if (geometry.getGeometryN(i) instanceof Polygon polygon) {
                    area += ringArea(polygon.getExteriorRing().getCoordinates());
                    for (int h = 0; h < polygon.getNumInteriorRing(); h++) {
                        area -= ringArea(polygon.getInteriorRingN(h).getCoordinates());
                    }
                }
            }
            logger.debug("Площа з GeoJSON: {} м2", area);
            return area;
        } catch (Exception e) {
            logger.error("Помилка обчислення площі з GeoJSON: {}", e.getMessage());
            return 0;
        }
    }

    /**
     * Площа багатокутника за точками меж.
     *
     * @return площа в квадратних метрах; 0, якщо точок менше трьох
     */
    public static double calculateAreaFromCoordinates(List<Coordinate> points) {
        if (points == null || points.size() < 3) {
            logger.warn("Недостатньо точок для обчислення площі (мінімум 3).");
            return 0;
        }
        double[] lat = new double[points.size()];
        double[] lon = new double[points.size()];
        for (int i = 0; i < points.size(); i++) {
            lat[i] = points.get(i).getLatitude();
            lon[i] = points.get(i).getLongitude();
        }
        // debug, а не info: 3D-вигляд рахує площу на кожен кадр обертання.
        double area = ringArea(lat, lon);
        logger.debug("Площа ділянки: {} м2", area);
        return area;
    }

    /**
     * Периметр за точками меж, м: сума сторін на еліпсоїді WGS84. Кожна сторона —
     * через радіуси кривини в її середній точці; для сторін до кількох кілометрів
     * похибка — міліметри (звірено з GeographicLib). Раніше спливне вікно
     * рахувало на кулі 6371 км (401 м), а 3D — на кулі 6378 км (402 м).
     */
    public static double calculatePerimeter(List<Coordinate> points) {
        if (points == null || points.size() < 2) return 0;
        double total = 0;
        for (int i = 0; i < points.size(); i++) {
            Coordinate p = points.get(i);
            Coordinate q = points.get((i + 1) % points.size());
            total += edgeLength(p.getLatitude(), p.getLongitude(), q.getLatitude(), q.getLongitude());
        }
        return total;
    }

    private static double edgeLength(double lat1, double lon1, double lat2, double lon2) {
        double phi = Math.toRadians((lat1 + lat2) / 2);
        double w = 1 - WGS84_E2 * Math.sin(phi) * Math.sin(phi);
        double meridional = WGS84_A * (1 - WGS84_E2) / (w * Math.sqrt(w));
        double primeVertical = WGS84_A / Math.sqrt(w);
        double dy = meridional * Math.toRadians(lat2 - lat1);
        double dx = primeVertical * Math.cos(phi) * Math.toRadians(lonOffset(lon2, lon1));
        return Math.hypot(dx, dy);
    }

    private static double ringArea(org.locationtech.jts.geom.Coordinate[] ring) {
        double[] lat = new double[ring.length];
        double[] lon = new double[ring.length];
        for (int i = 0; i < ring.length; i++) {
            lat[i] = ring[i].y;
            lon[i] = ring[i].x;
        }
        return ringArea(lat, lon);
    }

    /** Формула Гаусса в рівновеликих координатах; кінцева точка може дублювати першу. */
    private static double ringArea(double[] lat, double[] lon) {
        int n = lat.length;
        // Відносно першої точки: абсолютні координати — мільйони метрів, а
        // площа ділянки — тисячі, тож без зсуву формула губила б точність.
        double y0 = authalicY(lat[0]);
        double sum = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double xi = WGS84_A * Math.toRadians(lonOffset(lon[i], lon[0]));
            double yi = authalicY(lat[i]) - y0;
            double xj = WGS84_A * Math.toRadians(lonOffset(lon[j], lon[0]));
            double yj = authalicY(lat[j]) - y0;
            sum += xi * yj - xj * yi;
        }
        return Math.abs(sum) / 2;
    }

    /** Різниця довгот у [-180; 180), щоб ділянка на антимеридіані не «розірвалась». */
    private static double lonOffset(double lon, double lon0) {
        return ((lon - lon0 + 540) % 360) - 180;
    }

    /** y = a·q(φ)/2 — ордината рівновеликої циліндричної проєкції на еліпсоїді. */
    private static double authalicY(double latDeg) {
        double s = Math.sin(Math.toRadians(latDeg));
        double q = (1 - WGS84_E2) * (s / (1 - WGS84_E2 * s * s)
                - Math.log((1 - WGS84_E * s) / (1 + WGS84_E * s)) / (2 * WGS84_E));
        return WGS84_A * q / 2;
    }
}
