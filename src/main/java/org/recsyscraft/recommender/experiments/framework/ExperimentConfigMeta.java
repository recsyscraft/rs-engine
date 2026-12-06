package org.recsyscraft.recommender.experiments.framework;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parsed v1 configuration, prior to semantic validation and snapshot publication.
 */
public final class ExperimentConfigMeta {

    private ExperimentConfigMeta() {
    }

    public abstract static class ExpConfigMetaBase {

        public String name = "";

        public int bucketStart;

        public int bucketEnd;
    }

    public static final class ExpConfigMeta extends ExpConfigMetaBase {

        public String owner = "";

        public String desc = "";

        public final Map<String, Object> params = new LinkedHashMap<>();
    }

    public static final class DomainConfigMeta extends ExpConfigMetaBase {

        public final List<LayerConfigMeta> layers = new ArrayList<>();
    }

    public static final class LayerConfigMeta {

        public String name = "";

        public int hashBase;

        public String hashSeed = "";

        public final Map<String, Object> conditions = new LinkedHashMap<>();

        public final List<ExpConfigMeta> experiments = new ArrayList<>();
    }

    public static final class RootEntryConfigMeta {

        public int hashBase;

        public String hashSeed = "";

        public final List<LayerConfigMeta> launcherLayers = new ArrayList<>();

        public final List<DomainConfigMeta> domains = new ArrayList<>();
    }
}
