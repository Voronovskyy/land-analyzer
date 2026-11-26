package ua.edu.university.util;

import ua.edu.university.model.Coordinate;

import java.util.List;
import java.util.Locale;

/**
 * Будівельник HTML-контенту для відображення інтерактивної карти.
 * Генерує динамічний JavaScript код для бібліотеки Leaflet, поєднуючи
 * картографічні шари та результати аналізу земельних ділянок.
 */
public class MapHtmlBuilder {

    /** Групування тисяч пробілом, як у картці результату фронтенду. */
    private static final Locale UK = Locale.forLanguageTag("uk");

    /**
     * Стиль спливаючого вікна ділянки — як у картки «Результат аналізу» на
     * фронтенді: заголовок, координати з міткою, сірі плитки з підписами.
     * Кольори ті самі, що в App.css (iframe не бачить його змінних).
     */
    private static final String POPUP_CSS = String.join("\n",
            "        .plot-popup .leaflet-popup-content-wrapper { padding: 0; border-radius: 12px; box-shadow: 0 10px 28px rgba(15, 21, 33, .18), 0 1px 3px rgba(15, 21, 33, .08); }",
            "        .plot-popup .leaflet-popup-content { margin: 0; line-height: 1.35; }",
            "        .plot-popup a.leaflet-popup-close-button { top: 10px; right: 10px; width: 24px; height: 24px; border-radius: 6px; font: 18px/24px Arial, sans-serif; color: #95a5a6; }",
            "        .plot-popup a.leaflet-popup-close-button:hover { background: #f0f2f5; color: #2c3e50; }",
            "        .pp { width: 248px; padding: 14px; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; color: #2c3e50; }",
            "        .pp-title { padding-right: 28px; font-size: 15px; font-weight: 700; }",
            "        .pp-coords { display: flex; align-items: center; gap: 4px; margin-top: 3px; font-size: 12px; color: #7f8c8d; font-variant-numeric: tabular-nums; }",
            "        .pp-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 6px; margin-top: 12px; }",
            "        .pp-tile { display: flex; flex-direction: column; gap: 1px; padding: 8px 10px; border-radius: 8px; background: #f0f2f5; }",
            "        .pp-wide { grid-column: 1 / -1; }",
            "        .pp-label, .pp-sub { font-size: 11px; color: #7f8c8d; }",
            "        .pp-value { font-size: 15px; font-weight: 600; font-variant-numeric: tabular-nums; }",
            "        .pp-wide .pp-value { font-size: 17px; }",
            "        .pp-note { margin-top: 8px; padding: 7px 10px; border: 1px dashed #ccc; border-radius: 8px; font-size: 11.5px; color: #7f8c8d; text-wrap: balance; }");

    /** Мітка місця — та сама іконка, що біля координат у картці результату. */
    private static final String PIN_ICON = "<svg width=\"12\" height=\"12\" viewBox=\"0 0 24 24\" fill=\"none\""
            + " stroke=\"currentColor\" stroke-width=\"2.2\" stroke-linecap=\"round\" stroke-linejoin=\"round\""
            + " aria-hidden=\"true\"><path d=\"M12 21s-7-7.6-7-12a7 7 0 1 1 14 0c0 4.4-7 12-7 12z\"/>"
            + "<circle cx=\"12\" cy=\"9\" r=\"2.5\"/></svg>";

    /**
     * Головний метод побудови повної HTML-сторінки карти.
     */
    public static String build(double lat, double lon, int zoom, String geoJson,
                               List<Coordinate> boundaries, double areaM2, double perimeterM,
                               double priceUah, double priceUsd, double rate,
                               double elevation, double suitability) {

        StringBuilder html = new StringBuilder();
        appendHeader(html);
        appendMapContainer(html);
        appendScriptsStart(html, lat, lon, zoom);

        // Пріоритет відображення: спочатку офіційний GeoJSON, потім ручні межі
        if (geoJson != null && !geoJson.isEmpty()) {
            appendGeoJsonLayer(html, geoJson);
            appendPopup(html, "plotLayer", lat, lon, areaM2, perimeterM, priceUah, priceUsd, elevation);
        } else if (boundaries != null && !boundaries.isEmpty()) {
            appendManualBoundariesLayer(html, boundaries);
            appendPopup(html, "polygon", lat, lon, areaM2, perimeterM, priceUah, priceUsd, elevation);
        }

        appendHelperFunctions(html);
        appendScriptsEnd(html);

        return html.toString();
    }

    /**
     * Додає мета-дані, підключає Leaflet і стилі спливаючого вікна ділянки.
     */
    private static void appendHeader(StringBuilder html) {
        html.append("<!DOCTYPE html>\n<html>\n<head>\n")
                .append("    <meta charset=\"UTF-8\">\n")
                .append("    <link rel=\"stylesheet\" href=\"https://unpkg.com/leaflet@1.9.4/dist/leaflet.css\" />\n")
                .append("    <script src=\"https://unpkg.com/leaflet@1.9.4/dist/leaflet.js\"></script>\n")
                .append("    <style>\n")
                .append("        body { padding: 0; margin: 0; overflow: hidden; }\n")
                .append("        #map { height: 100vh; width: 100vw; transition: all 0.5s ease; }\n")
                .append(POPUP_CSS).append("\n")
                .append("    </style>\n")
                .append("</head>\n");
    }

    /**
     * Створює DOM-контейнер для карти.
     */
    private static void appendMapContainer(StringBuilder html) {
        html.append("<body>\n    <div id=\"map\"></div>\n");
    }

    /**
     * Ініціалізує карту та налаштовує перелік картографічних шарів.
     */
    private static void appendScriptsStart(StringBuilder html, double lat, double lon, int zoom) {
        html.append("    <script>\n")
                // Налаштування базових шарів (OSM, Супутник, Рельєф, NDVI)
                .append("        var osm = L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png');\n")
                .append("        var satellite = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}');\n")
                .append("        var terrainGroup = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/{z}/{y}/{x}');\n")
                .append("        var demLayer = L.tileLayer('https://{s}.tile.opentopomap.org/{z}/{x}/{y}.png');\n")
                .append("        var ndviLayer = L.tileLayer('https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2020_3857/default/g/{z}/{y}/{x}.jpg');\n")
                .append("        var slopeLayer = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/Elevation/World_Hillshade/MapServer/tile/{z}/{y}/{x}', {maxZoom:16});\n")
                // Створення об'єкта карти
                .append(String.format(Locale.US, "        var map = L.map('map', { center: [%f, %f], zoom: %d, layers: [osm] });\n", lat, lon, zoom))
                // Leaflet при кліку ставить фокус на карту (стрілки й +/− з клавіатури),
                // а focus() прокручує до елемента й сторінку, в яку вбудовано iframe.
                // Карта вища за вікно, тож сторінка з'їжджала на ~80 px і шапка з
                // пошуком зникала; Leaflet відновлює прокрутку лише свого вікна.
                // Фокус лишається, прокрутки немає; Tab з клавіатури прокручує як слід.
                .append("        (function (el) { var focus = el.focus; el.focus = function () { focus.call(el, { preventScroll: true }); }; })(map.getContainer());\n")
                // Реєстрація шарів для керування через Java
                .append("        var layers = {\n")
                .append("            'osm': osm, 'satellite': satellite, 'terrainGroup': terrainGroup,\n")
                .append("            'demLayer': demLayer, 'ndviLayer': ndviLayer,\n")
                .append("            'slopeLayer': slopeLayer\n")
                .append("        };\n")
                // Додавання стандартного контролера шарів
                .append("        var baseMaps = {\n")
                .append("            'Схема': osm, 'Супутник': satellite, 'Рельєф': terrainGroup,\n")
                .append("            'Висоти (DEM)': demLayer, 'Рослинність (NDVI)': ndviLayer,\n")
                .append("            'Схили (Hillshade)': slopeLayer\n")
                .append("        };\n")
                .append("        L.control.layers(baseMaps, null, {collapsed:true}).addTo(map);\n");
    }

    /**
     * Полігон ділянки з координат меж (введені точки, малювання, квадрат навколо адреси).
     */
    private static void appendManualBoundariesLayer(StringBuilder html, List<Coordinate> boundaries) {
        StringBuilder pts = new StringBuilder("[");
        for (Coordinate c : boundaries) {
            pts.append(String.format(Locale.US, "[%f, %f],", c.getLatitude(), c.getLongitude()));
        }
        pts.append("]");

        html.append("        var manualPoints = ").append(pts).append(";\n")
                .append("        var polygon = L.polygon(manualPoints,{color:'#e74c3c',fillColor:'#e74c3c',weight:2.5,fillOpacity:0.15}).addTo(map);\n")
                .append("        window.plotLayer = polygon;\n");
    }

    /**
     * Ділянка з GeoJSON: межі з кадастру або, якщо шукали за адресою, контур
     * об'єкта з OpenStreetMap (Nominatim). Тому джерело меж вікно не підписує:
     * стара позначка «ДЗК» стояла й на контурах будинків з OSM.
     */
    private static void appendGeoJsonLayer(StringBuilder html, String geoJson) {
        html.append("        var geojsonData = ").append(geoJson).append(";\n")
                .append("        var plotLayer = L.geoJson(geojsonData,{style:{color:'#e74c3c',fillColor:'#e74c3c',weight:2.5,fillOpacity:0.15}}).addTo(map);\n")
                .append("        window.plotLayer = plotLayer;\n");
    }

    /**
     * Спливаюче вікно ділянки, спільне для обох джерел меж.
     * <p>
     * Числа форматуються тут, у Java, за тими самими правилами, що й картка
     * результату (кома в дробах, пробіл між тисячами): Intl у WebView
     * desktop-версії може не мати української локалі. Площа й периметр — з
     * бекенду (GeoAnalysisUtil), а не з браузера: turf.area і map.distance
     * рахували на кулях різного радіуса й розходились із карткою та 3D.
     * <p>
     * Вікно відкривається після fitBounds, а сам fitBounds — без анімації. Раніше Leaflet
     * підсував карту під вікно ще для початкового виду, а fitBounds потім
     * зсував її назад, тож на вузькій карті верх вікна з хрестиком опинявся
     * за краєм.
     */
    private static void appendPopup(StringBuilder html, String layerVar,
                                    double lat, double lon, double areaM2, double perimeterM,
                                    double priceUah, double priceUsd, double elevation) {
        StringBuilder p = new StringBuilder("<div class=\"pp\">")
                .append("<div class=\"pp-title\">Земельна ділянка</div>")
                .append("<div class=\"pp-coords\">").append(PIN_ICON)
                .append(String.format(Locale.US, "%.6f, %.6f", lat, lon)).append("</div>")
                .append("<div class=\"pp-grid\">")
                .append(tile(true, "Площа", String.format(UK, "%.4f га", areaM2 / 10000),
                        String.format(UK, "%,.0f м²", areaM2)))
                .append(tile(false, "Периметр", String.format(UK, "%,.0f м", perimeterM), null))
                .append(tile(false, "Висота", Elevation.format(elevation, UK, "%.1f м"), "над рівнем моря"))
                .append(priceUah > 0
                        ? tile(true, "Оціночна вартість", String.format(UK, "%,.0f ₴", priceUah),
                                priceUsd > 0 ? String.format(UK, "≈ $%,.0f", priceUsd) : null)
                        : tile(true, "Оціночна вартість", "немає даних", null))
                .append("</div>")
                .append("<div class=\"pp-note\">Коефіцієнт придатності розраховується у PDF-звіті</div>")
                .append("</div>");

        // Відступ згори — під кнопки над картою (зум, «Намалювати ділянку» у
        // веб-версії, перемикач шарів): без нього на телефоні вікно ставало
        // під самий верх, і кнопки накривали його заголовок.
        html.append("        ").append(layerVar).append(".bindPopup(`").append(p)
                .append("`, {maxWidth: 300, className: 'plot-popup', autoPanPaddingTopLeft: [10, 64]});\n")
                .append("        map.fitBounds(").append(layerVar)
                .append(".getBounds(), {maxZoom: 17, padding: [40, 40], animate: false});\n")
                .append("        ").append(layerVar).append(".openPopup();\n");
    }

    private static String tile(boolean wide, String label, String value, String sub) {
        return "<div class=\"pp-tile" + (wide ? " pp-wide" : "") + "\">"
                + "<span class=\"pp-label\">" + label + "</span>"
                + "<span class=\"pp-value\">" + value + "</span>"
                + (sub != null ? "<span class=\"pp-sub\">" + sub + "</span>" : "")
                + "</div>";
    }

    /**
     * Додає JS-функції для взаємодії Java-контролера з картою.
     */
    private static void appendHelperFunctions(StringBuilder html) {
        html.append("\n")
                // Глобальні лічильники для відстеження завантаження тайлів
                .append("        window.tileLoadComplete = true;\n")
                .append("        window.tileLoadingCount = 0;\n")
                .append("        function attachTileEvents(layer) {\n")
                .append("            layer.on('tileloadstart', function() {\n")
                .append("                window.tileLoadingCount++;\n")
                .append("                window.tileLoadComplete = false;\n")
                .append("            });\n")
                .append("            layer.on('tileload tileerror', function() {\n")
                .append("                window.tileLoadingCount = Math.max(0, window.tileLoadingCount - 1);\n")
                .append("                if (window.tileLoadingCount === 0) window.tileLoadComplete = true;\n")
                .append("            });\n")
                .append("        }\n")
                .append("        [osm, satellite, terrainGroup, demLayer, ndviLayer, slopeLayer].forEach(attachTileEvents);\n")
                .append("\n")
                .append("        function showLayer(layerKey) {\n")
                .append("            window.tileLoadComplete = false;\n")
                .append("            window.tileLoadingCount = 0;\n")
                .append("            Object.values(layers).forEach(l => { if(map.hasLayer(l)) map.removeLayer(l); });\n")
                .append("            if (layers[layerKey]) layers[layerKey].addTo(map);\n")
                .append("            if (window.plotLayer) window.plotLayer.bringToFront();\n")
                .append("        }\n");
    }

    /**
     * Закриває теги скрипта та тіла документа.
     */
    private static void appendScriptsEnd(StringBuilder html) {
        html.append("    </script>\n</body>\n</html>");
    }
}