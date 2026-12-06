package org.recsyscraft.recommender.contracts;

/**
 * Records the source that supplied a parameter's effective value.
 */
public final class ParamSource {

    public enum Type {
        DEFAULT, LAUNCH_LAYER, EXPERIMENT
    }

    private final Type type;
    private final String layerName;
    private final String expName;

    private ParamSource(Type type, String layerName, String expName) {
        this.type = type;
        this.layerName = layerName;
        this.expName = expName;
    }

    public static ParamSource defaults() {
        return new ParamSource(Type.DEFAULT, null, null);
    }

    public static ParamSource launch(String layer) {
        return new ParamSource(Type.LAUNCH_LAYER, layer, null);
    }

    public static ParamSource experiment(String layer, String exp) {
        return new ParamSource(Type.EXPERIMENT, layer, exp);
    }

    public Type getType() {
        return type;
    }

    public String getLayerName() {
        return layerName;
    }

    public String getExpName() {
        return expName;
    }

    @Override
    public String toString() {
        switch (type) {
            case DEFAULT:
                return "default.parameters";
            case LAUNCH_LAYER:
                return "launch:" + layerName;
            case EXPERIMENT:
                return "exp:" + layerName + "/" + expName;
            default:
                throw new IllegalStateException("Unknown parameter source type: " + type);
        }
    }
}
