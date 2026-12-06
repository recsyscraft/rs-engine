package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.contracts.ExecutionEvent;
import org.recsyscraft.recommender.contracts.ExperimentAssignment;
import org.recsyscraft.recommender.contracts.ParameterSnapshot;
import org.recsyscraft.recommender.contracts.ParameterView;
import org.recsyscraft.recommender.contracts.TrafficResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Request execution context.
 *
 * <p>Holds request and execution references throughout the workflow, plus attributes, trace
 * messages, node configuration, and processor timings.
 */
public class ExecutionContext {

    private static final Logger logger = LoggerFactory.getLogger(ExecutionContext.class);
    private final EngineInput input;
    private final RequestMetadata metadata;
    private Deadline currentDeadline;
    private final List<ExecutionEvent> executionEvents = new ArrayList<>();

    long accountedSelfNanos;

    private final Request request;
    private final Execution execution;
    private NodeInvocation nodeInvocation;

    /**
     * Object attributes
     */
    private final Map<String, Object> props = new HashMap<>();

    /**
     * String attributes
     */
    private final Map<String, String> stringProps = new HashMap<>();

    /**
     * Floating-point attributes
     */
    private final Map<String, Double> doubleProps = new HashMap<>();

    /**
     * Trace messages
     */
    private final List<String> tracer = new ArrayList<>();

    /**
     * Processor timings in milliseconds
     */
    private final Map<String, Long> processorTimer = new HashMap<>();

    /**
     * History of previously delivered document IDs
     */
    private Set<String> pullHistory;

    private Set<String> recallExclusions = Set.of();

    public Set<String> getRecallExclusions() {
        return recallExclusions;
    }

    public void setRecallExclusions(Set<String> ids) {
        recallExclusions = Set.copyOf(ids);
    }

    private Map<String, Object> recallProfile = Map.of();

    public Map<String, Object> getRecallProfile() {
        return recallProfile;
    }

    public void setRecallProfile(Map<String, Object> profile) {
        recallProfile = org.recsyscraft.recommender.contracts.JsonValues.freezeMap(profile);
    }

    public ExecutionContext(Request request, Execution execution) {
        this.input = null;
        this.metadata = RequestMetadata.defaults();
        this.currentDeadline = metadata.getDeadline();
        this.request = request;
        this.execution = execution;
    }

    public ExecutionContext(EngineInput input, Execution execution) {
        if (input.getChain() != execution.getPlan()) {
            throw new IllegalArgumentException("Context plan differs from engine input");
        }

        this.input = input;
        this.metadata = input.getMetadata();
        this.currentDeadline = metadata.getDeadline();
        this.request = input.getRequest();
        this.execution = execution;
    }

    public RequestMetadata getMetadata() {
        return metadata;
    }

    public int getLimit() {
        return input == null ? 20 : input.getLimit();
    }

    public boolean isDebugEnabled() {
        return input != null && input.isDebugEnabled();
    }

    public Deadline getDeadline() {
        return currentDeadline;
    }

    public long remainingBudgetMillis() {
        return currentDeadline.remainingMillis();
    }

    void setDeadline(Deadline deadline) {
        currentDeadline = deadline;
    }

    void addExecutionEvent(ExecutionEvent event) {
        executionEvents.add(event);
    }

    public List<ExecutionEvent> getExecutionEvents() {
        return List.copyOf(executionEvents);
    }

    public ParameterView getParameters() {
        return input == null ? ParameterSnapshot.empty() : input.getTraffic().getParameters();
    }

    public TrafficResult getTrafficResult() {
        return input == null ? null : input.getTraffic();
    }

    public List<ExperimentAssignment> getAssignments() {
        return input == null ? List.of() : input.getTraffic().getAssignments();
    }

    public String getChainVersion() {
        return execution.getPlan().getVersion();
    }

    public String getScene() {
        return input == null ? "" : input.getTraffic().getScene();
    }

    public String getChainId() {
        return input == null ? request.get("chain") : input.getChainId();
    }

    public Map<String, String> getOriginalParameters() {
        return input == null ? Map.copyOf(request.getAllParams()) : input.getOriginalParameters();
    }

    public Map<String, String> getExecutionOverrides() {
        return input == null ? Map.of() : input.getExecutionOverrides();
    }

    // ---- request / execution ----
    public Request getRequest() {
        return request;
    }

    public Execution getExecution() {
        return execution;
    }

    public NodeInvocation getNodeInvocation() {
        if (nodeInvocation == null) {
            throw new IllegalStateException("No active processor node");
        }

        return nodeInvocation;
    }

    public Map<String, Object> getNodeConfig() {
        return getNodeInvocation().getConfig();
    }

    NodeInvocation getNodeInvocationOrNull() {
        return nodeInvocation;
    }

    void setNodeInvocation(NodeInvocation invocation) {
        nodeInvocation = invocation;
    }

    // ---- Object attributes ----

    /**
     * Returns an object attribute.
     */
    public Object getProperty(String key) {
        return props.get(key);
    }

    /**
     * Sets an object attribute.
     */
    public void setProperty(String key, Object value) {
        props.put(key, value);
    }

    public Map<String, Object> getProperties() {
        return props;
    }

    // ---- String attributes ----
    public void setStringProperty(String key, String value) {
        stringProps.put(key, value);
    }

    public String getStringProperty(String key) {
        return stringProps.get(key);
    }

    public Map<String, String> getStringProperties() {
        return stringProps;
    }

    // ---- Floating-point attributes ----
    public void setDoubleProperty(String key, double value) {
        doubleProps.put(key, value);
    }

    public double getDoubleProperty(String key) {
        Double v = doubleProps.get(key);

        return v == null ? 0.0 : v;
    }

    // ---- Trace messages ----

    /**
     * Records a trace message.
     *
     * @param msg        trace message
     * @param traceLevel trace level, defaulting to 1
     */
    public void trace(String msg, int traceLevel) {
        tracer.add(msg);
        if (traceLevel >= 1) {
            logger.trace("{}", msg);
        }
    }

    public void trace(String msg) {
        trace(msg, 1);
    }

    public List<String> getTrace() {
        return tracer;
    }

    // ---- Processor timings ----

    /**
     * Records a processor's execution time.
     *
     * @param processor node ID in chain-name:index form
     * @param tm        elapsed time in milliseconds
     */
    public void setProcessTime(String processor, long tm) {
        processorTimer.put(processor, tm);
    }

    public long getProcessTime(String processor) {
        Long v = processorTimer.get(processor);

        return v == null ? 0L : v;
    }

    public Map<String, Long> getProcessTimer() {
        return processorTimer;
    }

    // ---- Delivery history ----
    public void setPullHistory(Set<String> pullHistory) {
        this.pullHistory = pullHistory;
    }

    /**
     * Returns the delivery history set, initializing it lazily when needed.
     */
    public Set<String> getPullHistory() {
        if (pullHistory == null) {
            pullHistory = new HashSet<>();
        }

        return pullHistory;
    }
}
