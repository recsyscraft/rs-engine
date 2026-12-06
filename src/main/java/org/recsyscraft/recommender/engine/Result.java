package org.recsyscraft.recommender.engine;

import org.recsyscraft.recommender.model.Document;

import java.util.ArrayList;
import java.util.List;

/**
 * Mutable execution result.
 *
 * <p>Holds candidates, total hits, and a log buffer throughout the workflow; processors append or
 * reorder documents in this result.
 */
public class Result {

    /**
     * Document list
     */
    private final List<Document> documentList = new ArrayList<>();

    /**
     * Total recalled candidates, which may exceed the delivered count
     */
    private int totalHits = 0;

    private String degradationReason;

    /**
     * Log buffer
     */
    private final StringBuilder logSs = new StringBuilder();

    /**
     * Declare an intentional valid fallback; never infer degradation from a partial candidate
     * list.
     */
    public void markDegraded(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Missing degradation reason");
        }

        degradationReason = reason;
    }

    public String getDegradationReason() {
        return degradationReason;
    }

    public Result() {
    }

    /**
     * Returns the document list.
     */
    public List<Document> getDocumentList() {
        return documentList;
    }

    /**
     * Returns the total hit count.
     */
    public int getTotalHits() {
        return totalHits;
    }

    /**
     * Returns the current document count.
     */
    public int getHits() {
        return documentList.size();
    }

    /**
     * Returns the log buffer.
     */
    public StringBuilder getLogSs() {
        return logSs;
    }

    public void setTotalHits(int totalHits) {
        this.totalHits = totalHits;
    }

    /**
     * Resets the result.
     */
    public void reset() {
        documentList.clear();
        totalHits = 0;
        degradationReason = null;
        logSs.setLength(0);
    }

    /**
     * Appends a document.
     */
    public void appendDoc(Document doc) {
        documentList.add(doc);
    }

    /**
     * Replaces the document list.
     */
    public void setDocList(List<Document> docList) {
        documentList.clear();
        documentList.addAll(docList);
    }
}
