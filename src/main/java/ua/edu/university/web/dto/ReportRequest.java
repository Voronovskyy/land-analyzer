package ua.edu.university.web.dto;

import java.util.List;
import java.util.Map;

public class ReportRequest {

    private double lat;
    private double lon;
    private String title;
    private String areaHa;
    private String priceUah;
    private String priceUsd;
    /**
     * null — висоту не виміряно. Примітив тут не годиться: Jackson перетворив
     * би null на 0.0, і ділянка отримала б «0 м, висока ймовірність підтоплення».
     */
    private Double elevation;
    private double suitability;
    private String geoJson;
    private List<SearchResponse.LatLon> boundaries;
    private List<String> layers;
    private boolean aiEnabled;
    private String aiPassword;
    /**
     * Важливість чинників КП за шкалою 0–10, ключі — {@code SuitabilityWeights.KEYS}.
     * null — стандартні ваги (так шлють і клієнти, старші за цю функцію).
     */
    private Map<String, Double> weights;

    public double getLat() { return lat; }
    public void setLat(double lat) { this.lat = lat; }

    public double getLon() { return lon; }
    public void setLon(double lon) { this.lon = lon; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getAreaHa() { return areaHa; }
    public void setAreaHa(String areaHa) { this.areaHa = areaHa; }

    public String getPriceUah() { return priceUah; }
    public void setPriceUah(String priceUah) { this.priceUah = priceUah; }

    public String getPriceUsd() { return priceUsd; }
    public void setPriceUsd(String priceUsd) { this.priceUsd = priceUsd; }

    public Double getElevation() { return elevation; }
    public void setElevation(Double elevation) { this.elevation = elevation; }

    public double getSuitability() { return suitability; }
    public void setSuitability(double suitability) { this.suitability = suitability; }

    public String getGeoJson() { return geoJson; }
    public void setGeoJson(String geoJson) { this.geoJson = geoJson; }

    public List<SearchResponse.LatLon> getBoundaries() { return boundaries; }
    public void setBoundaries(List<SearchResponse.LatLon> boundaries) { this.boundaries = boundaries; }

    public List<String> getLayers() { return layers; }
    public void setLayers(List<String> layers) { this.layers = layers; }

    public boolean isAiEnabled() { return aiEnabled; }
    public void setAiEnabled(boolean aiEnabled) { this.aiEnabled = aiEnabled; }

    public String getAiPassword() { return aiPassword; }
    public void setAiPassword(String aiPassword) { this.aiPassword = aiPassword; }

    public Map<String, Double> getWeights() { return weights; }
    public void setWeights(Map<String, Double> weights) { this.weights = weights; }
}
