package org.recsyscraft.recommender.experiments.framework;

import org.recsyscraft.recommender.contracts.ExperimentAssignment;
import org.recsyscraft.recommender.contracts.ParamSource;
import org.recsyscraft.recommender.experiments.framework.ExperimentConfigMeta.DomainConfigMeta;
import org.recsyscraft.recommender.experiments.framework.ExperimentConfigMeta.ExpConfigMeta;
import org.recsyscraft.recommender.experiments.framework.ExperimentConfigMeta.LayerConfigMeta;
import org.recsyscraft.recommender.experiments.framework.ExperimentConfigMeta.RootEntryConfigMeta;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Build, validate and freeze one snapshot before publishing its volatile reference.
 */
public class ExperimentConfig {

    private static final Logger logger = LoggerFactory.getLogger(ExperimentConfig.class);
    private final Map<String, Object> defaults = new LinkedHashMap<>();
    private final List<Layer> launchLayers = new ArrayList<>();
    private final List<Domain> domains = new ArrayList<>();
    private final Set<String> layerNames = new HashSet<>();
    private final Set<String> domainNames = new HashSet<>();
    private final Set<String> allExperimentNames = new HashSet<>();
    private final Map<String, Domain> forcedDomains = new HashMap<>();
    private final Map<String, Layer> forcedLayers = new HashMap<>();
    private int rootHashBase;
    private String rootHashSeed;
    private String configPath;
    private String version;
    private String lastError = "";
    private boolean attempted;
    private boolean loaded;

    public int loadConfig(String path) {
        if (attempted) {
            lastError = "Create a new snapshot for each configuration load";

            return -1;
        }

        attempted = true;
        configPath = path;
        ConfigLoadHelper loader = new ConfigLoadHelper();
        loader.configPath = path;
        RootEntryConfigMeta root = new RootEntryConfigMeta();
        if (loader.loadDefaultParams(defaults) != 0 || loader.loadRootEntry(root) != 0) {
            lastError = loader.getLastError();

            return -1;
        }

        try {
            require(root.hashBase > 0, "domain_hash_base must be positive");
            require(!root.domains.isEmpty(), "At least one Domain is required");
            rootHashBase = root.hashBase;
            rootHashSeed = root.hashSeed;
            Set<String> launchParams = new HashSet<>();
            for (LayerConfigMeta meta : root.launcherLayers) {
                Layer layer = buildLayer(meta, true);
                for (String key : ((Experiment) layer.getExperiments().get(0)).getParameters()
                        .keySet()) {
                    if (!launchParams.add(key)) {
                        logger.warn("Parameter {} shared by Launch layers; later value wins", key);
                    }
                }

                launchLayers.add(layer);
            }

            for (DomainConfigMeta meta : root.domains) {
                require(domainNames.add(meta.name), "Duplicate Domain: " + meta.name);
                validateRange(meta.bucketStart, meta.bucketEnd, rootHashBase, meta.name);
                Domain domain = new Domain();
                domain.setName(meta.name);
                domain.setBucketStart(meta.bucketStart);
                domain.setBucketEnd(meta.bucketEnd);
                Set<String> params = new HashSet<>();
                Set<String> hashSuffixes = new HashSet<>();
                for (LayerConfigMeta layerMeta : meta.layers) {
                    Layer layer = buildLayer(layerMeta, false);
                    if (!hashSuffixes.add(layer.getHashSeed())) {
                        logger.warn("Identical Layer hash suffix in Domain {}: {}",
                                meta.name,
                                layer.getName());
                    }

                    Set<String> layerParams = new HashSet<>();
                    for (ExperimentBase candidate : layer.getExperiments()) {
                        Experiment exp = (Experiment) candidate;
                        forcedDomains.put(exp.getName(), domain);
                        forcedLayers.put(exp.getName(), layer);
                        domain.recordExperiment(exp.getName());
                        layerParams.addAll(exp.getParameters().keySet());
                    }

                    for (String key : layerParams) {
                        if (!params.add(key)) {
                            logger.warn(
                                    "Parameter {} shared by independent layers in Domain {}; later"
                                            + " value wins",
                                    key,
                                    meta.name);
                        }

                        domain.recordParameter(key);
                    }

                    domain.addLayer(layer);
                }

                domains.add(domain);
            }

            List<Domain> ordered = new ArrayList<>(domains);
            ordered.sort(Comparator.comparingInt(Domain::getBucketStart));
            int end = 0;
            for (Domain domain : ordered) {
                require(domain.getBucketStart() == end,
                        "Domain ranges must cover without gaps or overlap");
                end = domain.getBucketEnd();
            }

            require(end == rootHashBase, "Domain ranges must cover 100% of domain_hash_base");
            launchLayers.forEach(Layer::freeze);
            domains.forEach(Domain::freeze);
            version = UUID.randomUUID().toString();
            loaded = true;

            return 0;
        } catch (IllegalArgumentException error) {
            lastError = error.getMessage();
            logger.error("Invalid experiment config at {}: {}", path, lastError);

            return -1;
        }
    }

    private Layer buildLayer(LayerConfigMeta meta, boolean launch) {
        require(layerNames.add(meta.name), "Duplicate Layer reference/name: " + meta.name);
        require(meta.hashBase > 0, "Layer hash_base must be positive: " + meta.name);
        Layer layer = new Layer();
        layer.setName(meta.name);
        layer.setHashBase(meta.hashBase);
        layer.setHashSeed(meta.hashSeed);
        layer.setConditions(meta.conditions);
        List<ExpConfigMeta> ranges = new ArrayList<>(meta.experiments);
        ranges.sort(Comparator.comparingInt(item -> item.bucketStart));
        int previousEnd = 0;
        for (ExpConfigMeta item : ranges) {
            validateRange(item.bucketStart,
                    item.bucketEnd,
                    meta.hashBase,
                    meta.name + "/" + item.name);
            require(item.bucketStart >= previousEnd,
                    "Overlapping experiments in Layer: " + meta.name);
            previousEnd = item.bucketEnd;
        }

        if (launch) {
            require(meta.experiments.size() == 1 && ranges.get(0).bucketStart == 0
                            && ranges.get(0).bucketEnd == meta.hashBase,
                    "Launch requires one full-range experiment: " + meta.name);
        }

        for (ExpConfigMeta item : meta.experiments) {
            require(allExperimentNames.add(item.name), "Duplicate experiment name: " + item.name);
            Experiment exp = new Experiment();
            exp.setName(item.name);
            exp.setBucketStart(item.bucketStart);
            exp.setBucketEnd(item.bucketEnd);
            item.params.forEach(exp::setParameter);
            layer.addExperiment(exp);
        }

        return layer;
    }

    private static void validateRange(int start, int end, int base, String context) {
        require(start >= 0 && start < end && end <= base, "Invalid [start,end) range: " + context);
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalArgumentException(message);
        }
    }

    SplitResult split(RequestContext request) {
        if (!loaded) {
            return failure(SplitResult.Status.NOT_INITIALIZED);
        }

        String forcedInput = request.get("exp", null);
        Map<String, String> forced = new HashMap<>();
        Domain selected = null;
        if (forcedInput != null) {
            if (forcedInput.isEmpty()) {
                return failure(SplitResult.Status.INVALID_FORCED_EXPERIMENTS);
            }

            Set<String> targets = new HashSet<>();
            for (String raw : forcedInput.split(",", -1)) {
                String name = raw.trim();
                if (name.isEmpty() || !targets.add(name)) {
                    return failure(SplitResult.Status.INVALID_FORCED_EXPERIMENTS);
                }

                Domain domain = forcedDomains.get(name);
                Layer layer = forcedLayers.get(name);
                if (domain == null) {
                    return failure(SplitResult.Status.UNKNOWN_EXPERIMENT);
                }

                if ((selected != null && selected != domain)
                        || forced.putIfAbsent(layer.getName(), name) != null) {
                    return failure(SplitResult.Status.INVALID_FORCED_EXPERIMENTS);
                }

                selected = domain;
            }
        }

        Parameters parameters = new Parameters();
        List<Experiment> experiments = new ArrayList<>();
        List<ExperimentAssignment> assignments = new ArrayList<>();
        defaults.forEach((key, value) -> parameters.setValue(key, value, ParamSource.defaults()));
        for (Layer launch : launchLayers) {
            launch.apply(request, experiments, parameters, null, null, true, assignments);
        }

        Integer domainBucket = null;
        if (selected == null && !request.getUid().isEmpty()) {
            domainBucket = RequestContext.getUidHash(request.getUid() + rootHashSeed, rootHashBase);
            for (Domain domain : domains) {
                if (domain.inRange(domainBucket)) {
                    selected = domain;
                    break;
                }
            }
        }

        if (selected != null) {
            for (Layer layer : selected.getLayers()) {
                layer.apply(request,
                        experiments,
                        parameters,
                        selected.getName(),
                        forced.get(layer.getName()),
                        false,
                        assignments);
            }
        }

        SplitResult.Status status = request.getUid().isEmpty() ? SplitResult.Status.ANONYMOUS
                : SplitResult.Status.SUCCESS;

        return new SplitResult(status,
                version,
                experiments,
                parameters,
                !forced.isEmpty(),
                assignments,
                selected == null ? null : selected.getName(),
                domainBucket);
    }

    private SplitResult failure(SplitResult.Status status) {
        return new SplitResult(status, version, List.of(), new Parameters(), false);
    }

    public int doExp(RequestContext request, List<Experiment> output, Parameters parameters) {
        SplitResult result = split(request);
        if (!result.isSuccessful()) {
            return -1;
        }

        output.clear();
        output.addAll(result.getExperiments());
        parameters.reset();
        result.getParameters().getParams().forEach((key, value) -> parameters.setValue(key,
                value,
                result.getParameters().getSource(key)));

        return 0;
    }

    public void validateReferences(java.util.function.Consumer<Map<String, Object>> validator) {
        require(defaults.get("chain") instanceof String
                && !((String) defaults.get("chain")).isBlank(), "Default chain required");
        validator.accept(Collections.unmodifiableMap(defaults));
        List<Layer> layers = new ArrayList<>(launchLayers);
        domains.forEach(domain -> layers.addAll(domain.getLayers()));
        for (Layer layer : layers) {
            for (ExperimentBase experiment : layer.getExperiments()) {
                validator.accept(((Experiment) experiment).getParameters());
            }
        }
    }

    public boolean hasExperiment(String name) {
        return forcedLayers.containsKey(name);
    }

    public String getVersion() {
        return version;
    }

    public String getConfigPath() {
        return configPath;
    }

    public String getLastError() {
        return lastError;
    }
}
