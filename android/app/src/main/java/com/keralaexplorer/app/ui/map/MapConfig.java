package com.keralaexplorer.app.ui.map;

/**
 * Map constants (DEVELOPMENT_PLAN Q-05, Q-07; PRODUCT_REQUIREMENTS FR-030, NFR-024). The style
 * is OpenFreeMap's hosted Liberty style: no account or API key. The camera values describe
 * Kerala's geography only; they are not catalogue data.
 */
public final class MapConfig {

    /** OpenFreeMap Liberty style (Q-07). */
    public static final String STYLE_URL = "https://tiles.openfreemap.org/styles/liberty";

    /** NFR-024: visible credit, linked to the OpenStreetMap copyright page. */
    public static final String OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright";

    /** Font stack served by the Liberty style's glyph endpoint, for cluster counts. */
    public static final String[] LABEL_FONT = {"Noto Sans Bold"};

    /** Initial camera: centre of Kerala, zoomed to show the whole state. */
    public static final double KERALA_CENTER_LAT = 10.45;
    public static final double KERALA_CENTER_LON = 76.30;
    public static final double INITIAL_ZOOM = 6.6;
    public static final double MIN_ZOOM = 4.0;
    public static final double MAX_ZOOM = 18.0;

    /**
     * Clustering (FR-030, AC-014): points within 50 px merge into a cluster up to zoom 12; from
     * zoom 13 every destination is drawn individually.
     */
    public static final int CLUSTER_RADIUS_PX = 50;
    public static final int CLUSTER_MAX_ZOOM = 12;

    public static final String SOURCE_ID = "destinations";
    public static final String LAYER_CLUSTERS = "destination-clusters";
    public static final String LAYER_CLUSTER_COUNT = "destination-cluster-count";
    public static final String LAYER_POINTS = "destination-points";

    /**
     * Numbered pins of the trip selection (FR-040), drawn above the clusters from their own,
     * unclustered source so every selected destination stays visible at every zoom.
     */
    public static final String SELECTED_SOURCE_ID = "selected-destinations";
    public static final String LAYER_SELECTED_PINS = "selected-destination-pins";
    public static final String SELECTED_PIN_IMAGE = "selected-destination-pin";
    /** Text size of the pin number, in sp-like map units. */
    public static final float SELECTED_PIN_TEXT_SIZE = 13f;
    /** Distance from the pin's tip (the destination's position) up to the centre of its head. */
    public static final float SELECTED_PIN_HEAD_FROM_TIP_DP = 25.5f;

    /** Feature properties written by {@link MarkerGeoJson} and {@link SelectedPinGeoJson}. */
    public static final String PROP_ID = "id";
    public static final String PROP_NAME = "name";
    public static final String PROP_CATEGORY = "category";
    /** Position of a selected destination in the selection, from 1. */
    public static final String PROP_SEQUENCE = "seq";

    private MapConfig() {
    }
}
