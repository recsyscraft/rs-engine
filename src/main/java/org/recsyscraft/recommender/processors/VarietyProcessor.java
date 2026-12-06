package org.recsyscraft.recommender.processors;

import org.recsyscraft.recommender.engine.ExecutionContext;
import org.recsyscraft.recommender.engine.Processor;
import org.recsyscraft.recommender.engine.Request;
import org.recsyscraft.recommender.engine.Result;
import org.recsyscraft.recommender.model.Document;
import org.recsyscraft.recommender.model.UserProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Diversity reranking processor.
 *
 * <p>Reranks recalled or coarsely ranked documents greedily using penalties to diversify
 * categories, publishers, keywords, and other dimensions.
 *
 * <p>Algorithm: 1. Maintain accumulated penalties for each dimension. 2. Select the candidate with
 * the largest original score times accumulated penalty. 3. Multiply the selected document's
 * dimension penalties into the accumulated table. 4. Remove the oldest selected document's
 * penalties when it leaves the sliding window. 5. Limit each scan to the first N candidates using
 * lookahead pruning.
 */
@Component
public class VarietyProcessor extends Processor {

    private static final Logger logger = LoggerFactory.getLogger(VarietyProcessor.class);
    private static final double EPSILON = 0.01;
    private static final int PENALTY_OP_ADD = 0;
    private static final int PENALTY_OP_REMOVE = 1;

    // ---- common_value_t constant mappings ----
    private static final String NEWS_MAIN_CATEGORY = "main_category";
    private static final String NEWS_PUBLISHER = "publisher";
    private static final String NEWS_VKEYWORDS_V2 = "vkeywords_v2";
    private static final String NEWS_DIVERSITY_SCORE = "diversity_score";
    private static final String NEWS_MEDIA_LEVEL = "media_level";
    private static final String NEWS_TYPE = "type";
    private static final String NEWS_TYPE_VIDEO = "video";
    private static final String PROD_ID = "pid";
    private static final String NEWS_COLUMN_ID = "ncid";
    private static final String NEW_USER = "__NEW_USER__";
    private static final String SOURCE = "src";
    private static final int NCID_VIDEO = 28;
    private static final int NCID_CHN_HOT = 0;
    private static final int NCID_INTL_HOT = 29;

    public VarietyProcessor() {
    }

    @Override
    public String getName() {
        return "variety_processor";
    }

    // ====================================================================
    // Internal parameter classes
    // ====================================================================

    /**
     * Diversity parameters
     */
    private static class DiversityParam {

        UpParam upParam;

        double categoryPenalty = 0.75;

        String defaultMainCategory = "";

        double publisherPenalty = 1.0;

        double keywordPenalty = 0.4;

        double keywordThreshold = 0.1;

        String keywordVersion = NEWS_VKEYWORDS_V2;

        int lookaheadCount = 150;

        int slidingWindow = 6;

        int docLimit = 150;

        String prodId = "";

        int ncid = 0;

        String scoreName = "click_score";

        double diversityPunishmentGain = 1;

        boolean debug = false;

        final Map<String, Double> punishKeysToValues = new LinkedHashMap<>();

        final Map<String, String> punishKeysToTypes = new LinkedHashMap<>();

        double defaultCategoryPenalty = 0.75;
    }

    /**
     * User-profile-based personalized penalty parameters Derives personalized category penalties
     * from user interests.
     */
    private static class UpParam {

        final Map<String, Double> cat2penalty = new HashMap<>();

        /**
         * Initializes personalized category penalties.
         *
         * @param userProfile        user profile
         * @param thresholdStrategy  threshold strategy: type 1 uses a weight threshold; type 2 uses
         *                           top N
         * @param categoryPenaltyStr penalty coefficient string
         * @param type               1 = weight threshold, 2 = top N
         * @return 0 on success, -1 on failure
         */
        int init(UserProfile userProfile,
                String thresholdStrategy,
                String categoryPenaltyStr,
                int type) {
            if (userProfile == null) {
                return -1;
            }

            Map<String, Double> weights = userProfile.getCategoryWeights();
            if (weights == null || weights.isEmpty()) {
                return -1;
            }

            try {
                double penaltyBase = Double.parseDouble(categoryPenaltyStr);
                if (type == 2) {
                    // top N strategy: apply penalties to the N categories with the highest interest
                    // weights.
                    int topN = Integer.parseInt(thresholdStrategy);
                    List<Map.Entry<String, Double>> sorted = new ArrayList<>(weights.entrySet());
                    sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
                    for (int i = 0; i < Math.min(topN, sorted.size()); i++) {
                        cat2penalty.put(sorted.get(i).getKey(), penaltyBase);
                    }

                } else if (type == 1) {
                    // Weight threshold strategy: penalize categories whose interest weight meets
                    // the threshold.
                    double threshold = Double.parseDouble(thresholdStrategy);
                    for (Map.Entry<String, Double> e : weights.entrySet()) {
                        if (e.getValue() >= threshold) {
                            cat2penalty.put(e.getKey(), penaltyBase);
                        }
                    }
                }

                return 0;
            } catch (NumberFormatException e) {
                return -1;
            }
        }
    }

    // ====================================================================
    // Core helper methods
    // ====================================================================

    /**
     * Returns the configured score_name field when present, otherwise the default document score.
     */
    private double getScore(Document doc, DiversityParam param) {
        if (param.scoreName != null && !param.scoreName.isEmpty()
                && doc.hasField(param.scoreName)) {
            return doc.getFieldAsDouble(param.scoreName);
        }

        return doc.getScore();
    }

    /**
     * Checks whether category diversity is enabled. Enabled for domestic trending (ncid=0),
     * international trending (ncid=29), and video (ncid=28).
     */
    private boolean enableCategoryDiversity(int ncid) {
        return ncid == NCID_CHN_HOT || ncid == NCID_INTL_HOT || ncid == NCID_VIDEO;
    }

    // ====================================================================
    // Accumulated penalty updates
    // ====================================================================

    /**
     * Updates the accumulated penalty table.
     *
     * @param op                   PENALTY_OP_ADD or PENALTY_OP_REMOVE
     * @param param                diversity parameters
     * @param doc                  selected or removed document
     * @param accumulatedPenalties dimension key to accumulated penalty product
     */
    private void updateAccumulatedPenalties(int op,
            DiversityParam param,
            Document doc,
            Map<String, Double> accumulatedPenalties) {
        // ---- Category dimension ----
        if (enableCategoryDiversity(param.ncid)) {
            String category = doc.getFieldAsString(NEWS_MAIN_CATEGORY);
            if (category.isEmpty() && !param.defaultMainCategory.isEmpty()) {
                category = param.defaultMainCategory;
                doc.setField(NEWS_MAIN_CATEGORY + "_default", param.defaultMainCategory);
            }

            if (!category.isEmpty()) {
                double categoryPenalty = accumulatedPenalties.getOrDefault(penaltyKey("category",
                        category), 0.0);
                if (categoryPenalty == 0) {
                    categoryPenalty = 1.0;
                }

                double penalty = param.categoryPenalty;
                if (param.upParam != null && param.upParam.cat2penalty.containsKey(category)) {
                    penalty = param.upParam.cat2penalty.get(category);
                }

                if (op == PENALTY_OP_ADD) {
                    categoryPenalty *= penalty;
                } else {
                    categoryPenalty /= penalty;
                }

                accumulatedPenalties.put(penaltyKey("category", category), categoryPenalty);
            }
        }

        // ---- Publisher dimension ----
        if (param.publisherPenalty != 1) {
            String publisher = doc.getFieldAsString(NEWS_PUBLISHER);
            if (!publisher.isEmpty()) {
                double publisherPenalty = accumulatedPenalties.getOrDefault(penaltyKey("publisher",
                        publisher), 0.0);
                if (publisherPenalty == 0) {
                    publisherPenalty = 1.0;
                }

                if (op == PENALTY_OP_ADD) {
                    publisherPenalty *= param.publisherPenalty;
                } else {
                    publisherPenalty /= param.publisherPenalty;
                }

                accumulatedPenalties.put(penaltyKey("publisher", publisher), publisherPenalty);
            }
        }

        // ---- Keyword dimension ----
        Map<String, Double> keywords = doc.getWeightedField(param.keywordVersion);
        for (Map.Entry<String, Double> e : keywords.entrySet()) {
            if (e.getValue() < param.keywordThreshold) {
                continue;
            }

            double keywordPenalty = accumulatedPenalties.getOrDefault(penaltyKey(
                    "keyword:" + param.keywordVersion, e.getKey()), 0.0);
            if (keywordPenalty == 0) {
                keywordPenalty = 1.0;
            }

            if (op == PENALTY_OP_ADD) {
                keywordPenalty *= param.keywordPenalty;
            } else {
                keywordPenalty /= param.keywordPenalty;
            }

            accumulatedPenalties.put(penaltyKey("keyword:" + param.keywordVersion, e.getKey()),
                    keywordPenalty);
        }

        // ---- Custom penalty fields (other_punish_keys) ----
        if (enableCategoryDiversity(param.ncid)) {
            for (Map.Entry<String, Double> punishEntry : param.punishKeysToValues.entrySet()) {
                String punishKeyName = punishEntry.getKey();
                String type = param.punishKeysToTypes.get(punishKeyName);
                if ("keys".equals(type)) {
                    // Weighted keyword field: apply a penalty to each keyword.
                    Map<String, Double> weightedKeys = doc.getWeightedField(punishKeyName);
                    for (Map.Entry<String, Double> docEntry : weightedKeys.entrySet()) {
                        double existPenalty = accumulatedPenalties.getOrDefault(penaltyKey(
                                "custom:" + punishKeyName, docEntry.getKey()), 0.0);
                        if (existPenalty == 0) {
                            existPenalty = 1.0;
                        }

                        if (op == PENALTY_OP_ADD) {
                            existPenalty *= punishEntry.getValue();
                        } else {
                            existPenalty /= punishEntry.getValue();
                        }

                        accumulatedPenalties.put(penaltyKey("custom:" + punishKeyName,
                                docEntry.getKey()), existPenalty);
                    }

                } else {
                    // Scalar field: penalize when type is key or matches the field value.
                    String keyName = doc.getFieldAsString(punishKeyName);
                    if ("key".equals(type) || (!"key".equals(type) && type.equals(keyName))) {
                        String penaltyIdentity = penaltyKey("custom:" + punishKeyName, keyName);
                        double existPenalty = accumulatedPenalties.getOrDefault(penaltyIdentity,
                                0.0);
                        if (existPenalty == 0) {
                            existPenalty = 1.0;
                        }

                        if (op == PENALTY_OP_ADD) {
                            existPenalty *= punishEntry.getValue();
                        } else {
                            existPenalty /= punishEntry.getValue();
                        }

                        accumulatedPenalties.put(penaltyIdentity, existPenalty);
                    }
                }
            }
        }
    }

    // Include the dimension and length to prevent collisions among category, publisher, and keyword
    // names.
    private static String penaltyKey(String dimension, String value) {
        return dimension.length() + ":" + dimension + value;
    }

    // ====================================================================
    // Penalty calculation
    // ====================================================================

    /**
     * Computes the document's total penalty under the current accumulated penalties. Multiplies
     * penalties across dimensions to obtain the final coefficient.
     */
    private double calcPenalty(Map<String, Double> accumulatedPenalties,
            Document doc,
            DiversityParam param) {
        double penalty = 1.0;
        List<String> diversityType = new ArrayList<>();
        // ---- Categories ----
        if (enableCategoryDiversity(param.ncid)) {
            String category = doc.getFieldAsString(NEWS_MAIN_CATEGORY);
            if (category.isEmpty() && !param.defaultMainCategory.isEmpty()) {
                category = param.defaultMainCategory;
                doc.setField(NEWS_MAIN_CATEGORY + "_default", param.defaultMainCategory);
            }

            if (!category.isEmpty()) {
                Double p = accumulatedPenalties.get(penaltyKey("category", category));
                if (p != null) {
                    penalty *= p;
                    if (param.debug && p < 1.0) {
                        diversityType.add(category);
                    }
                }
            }
        }

        // ---- Publishers ----
        if (param.publisherPenalty != 1) {
            String publisher = doc.getFieldAsString(NEWS_PUBLISHER);
            if (!publisher.isEmpty()) {
                Double p = accumulatedPenalties.get(penaltyKey("publisher", publisher));
                if (p != null) {
                    penalty *= p;
                    if (param.debug && p < 1.0) {
                        diversityType.add(publisher);
                    }
                }
            }
        }

        // ---- Keywords ----
        Map<String, Double> keywords = doc.getWeightedField(param.keywordVersion);
        for (Map.Entry<String, Double> e : keywords.entrySet()) {
            if (e.getValue() < param.keywordThreshold) {
                continue;
            }

            Double p = accumulatedPenalties.get(penaltyKey("keyword:" + param.keywordVersion,
                    e.getKey()));
            if (p != null) {
                penalty *= p;
                if (param.debug && p < 1.0) {
                    diversityType.add(e.getKey());
                }
            }
        }

        // ---- Custom penalty fields ----
        if (enableCategoryDiversity(param.ncid)) {
            for (Map.Entry<String, Double> punishEntry : param.punishKeysToValues.entrySet()) {
                String punishKeyName = punishEntry.getKey();
                String type = param.punishKeysToTypes.get(punishKeyName);
                if ("keys".equals(type)) {
                    Map<String, Double> weightedKeys = doc.getWeightedField(punishKeyName);
                    for (Map.Entry<String, Double> docEntry : weightedKeys.entrySet()) {
                        Double p = accumulatedPenalties.get(penaltyKey("custom:" + punishKeyName,
                                docEntry.getKey()));
                        if (p != null) {
                            penalty *= p;
                            if (param.debug && p < 1.0) {
                                diversityType.add(docEntry.getKey());
                            }
                        }
                    }

                } else {
                    String keyName = doc.getFieldAsString(punishKeyName);
                    if ("key".equals(type) || (!"key".equals(type) && type.equals(keyName))) {
                        String penaltyIdentity = penaltyKey("custom:" + punishKeyName, keyName);
                        Double p = accumulatedPenalties.get(penaltyIdentity);
                        if (p != null) {
                            penalty *= p;
                            if (param.debug && p < 1.0) {
                                diversityType.add(punishKeyName + "_" + keyName);
                            }
                        }
                    }
                }
            }
        }

        if (param.debug) {
            doc.setField("diversity_type", diversityType);
        }

        return penalty;
    }

    // ====================================================================
    // Parameter loading
    // ====================================================================

    /**
     * Reads diversity parameters from the request. Supports three override levels: defaults,
     * new-user parameters, then video-channel parameters.
     */
    private void readParam(DiversityParam param, Request req) {
        param.categoryPenalty = req.getDouble("diversity_category_penalty", 0.75);
        param.defaultMainCategory = req.get("diversity_default_main_category", "");
        param.publisherPenalty = req.getDouble("diversity_publisher_penalty", 1.0);
        param.keywordPenalty = req.getDouble("diversity_keyword_penalty", 0.4);
        param.keywordThreshold = req.getDouble("diversity_keyword_threshold", 0.1);
        param.keywordVersion = req.get("diversity_keyword_version", NEWS_VKEYWORDS_V2);
        param.lookaheadCount = req.getInt("diversity_lookahead_count", 150);
        param.slidingWindow = req.getInt("diversity_sliding_window", 6);
        param.docLimit = req.getInt("diversity_doc_limit", 150);
        param.prodId = req.get(PROD_ID, "");
        param.ncid = req.getInt(NEWS_COLUMN_ID, 0);
        param.scoreName = req.get("post_ranking_t_score", "click_score");
        String otherPunishKeys = req.get("other_punish_keys", "");
        param.diversityPunishmentGain = req.getDouble("diversity_punishment_gain", 1);
        param.debug = "true".equals(req.get("debug", ""));
        // ---- New-user parameter overrides ----
        if ("true".equals(req.get(NEW_USER, ""))) {
            param.categoryPenalty = req.getDouble("diversity_new_user_category_penalty",
                    param.categoryPenalty);
            param.defaultMainCategory = req.get("diversity_new_user_default_main_category",
                    param.defaultMainCategory);
            param.publisherPenalty = req.getDouble("diversity_new_user_publisher_penalty",
                    param.publisherPenalty);
            param.keywordPenalty = req.getDouble("diversity_new_user_keyword_penalty",
                    param.keywordPenalty);
            param.keywordThreshold = req.getDouble("diversity_new_user_keyword_threshold",
                    param.keywordThreshold);
            param.keywordVersion = req.get("diversity_new_user_keyword_version",
                    param.keywordVersion);
            param.lookaheadCount = req.getInt("diversity_new_user_lookahead_count",
                    param.lookaheadCount);
            param.slidingWindow = req.getInt("diversity_new_user_sliding_window",
                    param.slidingWindow);
            param.docLimit = req.getInt("diversity_new_user_doc_limit", param.docLimit);
            otherPunishKeys = req.get("new_user_other_punish_keys", "");
            param.diversityPunishmentGain = req.getDouble("diversity_new_user_punishment_gain", 1);
        }

        // ---- Video-channel parameter overrides ----
        if (param.ncid == NCID_VIDEO) {
            param.categoryPenalty = req.getDouble("diversity_video_category_penalty",
                    param.categoryPenalty);
            param.defaultMainCategory = req.get("diversity_video_default_main_category", "");
            param.publisherPenalty = req.getDouble("diversity_video_publisher_penalty",
                    param.publisherPenalty);
            param.keywordPenalty = req.getDouble("diversity_video_keyword_penalty",
                    param.keywordPenalty);
            param.keywordThreshold = req.getDouble("diversity_video_keyword_threshold",
                    param.keywordThreshold);
            param.keywordVersion = req.get("diversity_video_keyword_version", param.keywordVersion);
            param.lookaheadCount = req.getInt("diversity_video_lookahead_count", 300);
            param.slidingWindow = req.getInt("diversity_video_sliding_window", param.slidingWindow);
            param.docLimit = req.getInt("diversity_video_doc_limit", 300);
            otherPunishKeys = req.get("video_other_punish_keys", "");
            param.diversityPunishmentGain = req.getDouble("diversity_video_punishment_gain", 1);
        }

        // ---- Parse custom penalty fields ----
        // Format: field_name:penalty_value:type,field_name2:value2:type2
        // type supports "key" for scalar fields, "keys" for weighted keywords, or a literal field
        // value to match.
        if (!otherPunishKeys.isEmpty()) {
            String[] punishKeysArr = otherPunishKeys.split(",");
            for (String punishKeyInfo : punishKeysArr) {
                String[] infoArr = punishKeyInfo.split(":");
                if (infoArr.length != 3) {
                    logger.warn("punish info {} is not qualified", punishKeyInfo);
                    continue;
                }

                String punishKeyName = infoArr[0];
                double punishValue;
                try {
                    punishValue = Double.parseDouble(infoArr[1]);
                } catch (NumberFormatException e) {
                    continue;
                }

                String punishType = infoArr[2];
                // Supports the abbreviated field_name=type:value:type form.
                if (punishKeyName.contains("=")) {
                    String[] tmp = punishKeyName.split("=", -1);
                    if (tmp.length != 2 || tmp[0].isEmpty() || tmp[1].isEmpty()) {
                        continue;
                    }

                    punishType = tmp[1];
                    punishKeyName = tmp[0];
                }

                param.punishKeysToValues.put(punishKeyName, punishValue);
                param.punishKeysToTypes.put(punishKeyName, punishType);
            }
        }

        if (param.slidingWindow < 1) {
            param.slidingWindow = 1;
        }

        param.defaultCategoryPenalty = param.categoryPenalty;
    }

    // ====================================================================
    // Special-attribute diversity (minimum high-tier media coverage)
    // ====================================================================

    /**
     * Checks whether the document satisfies media_level == 10.
     */
    private boolean isMediaLevelSatisfied(Document doc, String attribute) {
        int mediaLevel = doc.getFieldAsInt(attribute);

        return mediaLevel == 10;
    }

    /**
     * Reranks for special-attribute diversity.
     *
     * <p>Prioritizes high-tier media (media_level=10) on the home and international trending
     * channels, ensuring coverage among the first N entries defined by diversity_media_count.
     */
    private void specialAttributeDiversity(Request req,
            List<Document> origDocs,
            List<Document> resultDocs,
            DiversityParam param,
            String attribute) {
        if (origDocs.size() <= 1) {
            return;
        }

        Map<String, Double> accumulatedPenalties = new HashMap<>();
        // Select the first document satisfying the attribute.
        Iterator<Document> it = origDocs.iterator();
        while (it.hasNext()) {
            Document doc = it.next();
            if (isMediaLevelSatisfied(doc, attribute)) {
                doc.setField(NEWS_DIVERSITY_SCORE, getScore(doc, param));
                resultDocs.add(doc);
                it.remove();
                break;
            }
        }

        if (resultDocs.isEmpty()) {
            logger.info("None docs has such attribute:{}", attribute);
            return;
        }

        updateAccumulatedPenalties(PENALTY_OP_ADD,
                param,
                resultDocs.get(resultDocs.size() - 1),
                accumulatedPenalties);
        // Start index of the sliding window.
        int resultDocsP1 = 0;
        int diversityMediaCount = req.getInt("diversity_media_count", 0);
        while (!origDocs.isEmpty() && resultDocs.size() < diversityMediaCount) {
            double maxScore = -1;
            Document currBest = null;
            for (Document origDoc : origDocs) {
                if (!isMediaLevelSatisfied(origDoc, attribute)) {
                    continue;
                }

                double score = getScore(origDoc, param);
                // Candidates descend by original score; stop when the current score cannot beat the
                // best known score.
                if (score < maxScore) {
                    break;
                }

                score *= calcPenalty(accumulatedPenalties, origDoc, param);
                if (score > maxScore) {
                    maxScore = score;
                    currBest = origDoc;
                }
            }

            if (maxScore == -1) {
                break;
            }

            currBest.setField(NEWS_DIVERSITY_SCORE, maxScore);
            resultDocs.add(currBest);
            origDocs.remove(currBest);
            updateAccumulatedPenalties(PENALTY_OP_ADD,
                    param,
                    resultDocs.get(resultDocs.size() - 1),
                    accumulatedPenalties);
            // Sliding window: remove the oldest selected document's penalties when the window
            // exceeds its size.
            if (resultDocs.size() > param.slidingWindow && resultDocsP1 < resultDocs.size()) {
                updateAccumulatedPenalties(PENALTY_OP_REMOVE,
                        param,
                        resultDocs.get(resultDocsP1),
                        accumulatedPenalties);
                resultDocsP1++;
            }
        }
    }

    // ====================================================================
    // Core diversity reranking
    // ====================================================================

    /**
     * Core diversity reranking algorithm.
     *
     * <p>Greedily selects the candidate with the largest original score times accumulated penalty,
     * using a sliding window for local diversity and lookahead for pruning.
     */
    private void diversity(List<Document> origDocs,
            List<Document> resultDocs,
            DiversityParam param) {
        if (origDocs.size() <= 1) {
            for (Document doc : origDocs) {
                doc.setField(NEWS_DIVERSITY_SCORE, getScore(doc, param));
            }

            resultDocs.addAll(origDocs);
            return;
        }

        Map<String, Double> accumulatedPenalties = new HashMap<>();
        // Seed with the first document, which has the highest original score in the sorted
        // candidates.
        if (resultDocs.isEmpty()) {
            Document first = origDocs.remove(0);
            first.setField(NEWS_DIVERSITY_SCORE, getScore(first, param));
            resultDocs.add(first);
            updateAccumulatedPenalties(PENALTY_OP_ADD,
                    param,
                    resultDocs.get(resultDocs.size() - 1),
                    accumulatedPenalties);
        } else {
            // Accumulate penalties from prefilled results, such as specialAttributeDiversity
            // output.
            for (Document doc : resultDocs) {
                updateAccumulatedPenalties(PENALTY_OP_ADD, param, doc, accumulatedPenalties);
            }
        }

        // Start index of the sliding window.
        int resultDocsP1 = 0;
        while (!origDocs.isEmpty() && resultDocs.size() < param.docLimit) {
            double maxScore = -1;
            Document currBest = null;
            int lookahead = param.lookaheadCount;
            for (Document origDoc : origDocs) {
                if (lookahead <= 0) {
                    break;
                }

                double score = getScore(origDoc, param);
                // Stop early because candidates descend by original score.
                if (score < maxScore) {
                    break;
                }

                score *= calcPenalty(accumulatedPenalties, origDoc, param);
                if (score > maxScore) {
                    maxScore = score;
                    currBest = origDoc;
                }

                lookahead--;
            }

            if (maxScore == -1) {
                break;
            }

            // Position gain: later positions receive stronger penalties via
            // diversity_punishment_gain.
            int curPos = resultDocs.size() + 1;
            if (param.diversityPunishmentGain != 1) {
                maxScore *= Math.pow(param.diversityPunishmentGain, curPos);
                if (maxScore > 1) {
                    maxScore = 1;
                }
            }

            currBest.setField(NEWS_DIVERSITY_SCORE, maxScore);
            resultDocs.add(currBest);
            origDocs.remove(currBest);
            updateAccumulatedPenalties(PENALTY_OP_ADD,
                    param,
                    resultDocs.get(resultDocs.size() - 1),
                    accumulatedPenalties);
            // Sliding window
            if (resultDocs.size() > param.slidingWindow && resultDocsP1 < resultDocs.size()) {
                updateAccumulatedPenalties(PENALTY_OP_REMOVE,
                        param,
                        resultDocs.get(resultDocsP1),
                        accumulatedPenalties);
                resultDocsP1++;
            }
        }

        // Append remaining documents in their original order without further diversification.
        for (Document doc : origDocs) {
            doc.setField(NEWS_DIVERSITY_SCORE, getScore(doc, param));
            resultDocs.add(doc);
        }
    }

    // ====================================================================
    // Helper methods
    // ====================================================================

    /**
     * Separates text/image content from videos. Documents whose type field is "video" are treated
     * as videos.
     */
    private void splitVideo(List<Document> docList,
            List<Document> articleList,
            List<Document> videoList) {
        for (Document doc : docList) {
            String docType = doc.getFieldAsString(NEWS_TYPE);
            if (NEWS_TYPE_VIDEO.equalsIgnoreCase(docType)) {
                videoList.add(doc);
            } else {
                articleList.add(doc);
            }
        }
    }

    /**
     * Logs the document list for debugging.
     */
    private void printfDoc(ExecutionContext context, List<Document> docList, String title) {
        int i = 0;
        for (Document doc : docList) {
            context.trace(String.format("title=%s,doc_id=%s,src=%d,i=%d",
                    title,
                    doc.getId(),
                    doc.getFieldAsLong(SOURCE),
                    i++));
        }
    }

    /**
     * Removes repeated publishers from the top section. Deduplicates content from the same
     * publisher among the first ten entries.
     */
    private void cleanTopPublisherDoc(ExecutionContext context, Result result, boolean flag) {
        List<Document> docs = result.getDocumentList();
        if (docs.size() <= 1) {
            return;
        }

        java.util.Set<String> seenPublishers = new java.util.HashSet<>();
        int topLimit = Math.min(docs.size(), 10);
        Iterator<Document> it = docs.iterator();
        int idx = 0;
        while (it.hasNext() && idx < topLimit) {
            Document doc = it.next();
            String publisher = doc.getFieldAsString(NEWS_PUBLISHER);
            if (!publisher.isEmpty() && seenPublishers.contains(publisher)) {
                it.remove();
            } else {
                if (!publisher.isEmpty()) {
                    seenPublishers.add(publisher);
                }
            }

            idx++;
        }
    }

    // ====================================================================
    // Main entry point
    // ====================================================================
    @Override
    public int process(ExecutionContext context, Result result) {
        // Call downstream processors first to obtain candidate documents.
        int downstreamCode = callNextProcessor(context, result);
        if (downstreamCode != 0) {
            return downstreamCode;
        }

        Request req = context.getRequest();
        // ---- Check bypass conditions ----
        boolean enableNewuserDiversity = req.getBoolean("enable_newuser_diversity", true);
        UserProfile userProfile = (UserProfile) context.getProperty(UserProfile.class.getName());
        if (!enableNewuserDiversity && userProfile != null && userProfile.isNewUser()) {
            return 0;
        }

        // Read the diversity flag from the phase3 parameter layer.
        if ("false".equals(req.getByLayer("phase3", "diversity"))) {
            context.trace("in processor [diversity] --> SKIP");

            return 0;
        }

        // ---- Personalized user-profile category penalties (up category) ----
        // Prefer diversity_cat_up_top_thres for the top N strategy;
        // otherwise read diversity_cat_up_weight_thres for the weight threshold strategy.
        String upCategoryThresholdStrategy = req.get("diversity_cat_up_top_thres", "");
        String upCategoryPenalty = "";
        int type = -1;
        if (!upCategoryThresholdStrategy.isEmpty()) {
            upCategoryPenalty = req.get("diversity_cat_penalty", "");
            if (upCategoryPenalty.isEmpty()) {
                logger.warn("diversity_cat_penalty is empty");
            } else {
                // Top N strategy
                type = 2;
            }

        } else {
            upCategoryThresholdStrategy = req.get("diversity_cat_up_weight_thres", "");
            if (!upCategoryThresholdStrategy.isEmpty()) {
                upCategoryPenalty = req.get("diversity_cat_penalty", "");
                if (upCategoryPenalty.isEmpty()) {
                    logger.warn("diversity_cat_penalty is empty");
                } else {
                    // Weight threshold strategy
                    type = 1;
                }
            }
        }

        DiversityParam param = new DiversityParam();
        boolean doUpCategory =
                !upCategoryThresholdStrategy.isEmpty() && !upCategoryPenalty.isEmpty();
        if (doUpCategory) {
            UpParam localUpParam = new UpParam();
            int ret = localUpParam.init(userProfile,
                    upCategoryThresholdStrategy,
                    upCategoryPenalty,
                    type);
            if (ret == 0) {
                param.upParam = localUpParam;
            } else {
                param.upParam = null;
            }

        } else {
            param.upParam = null;
        }

        // ---- Read diversity parameters ----
        readParam(param, req);
        // ---- Get candidates and separate text/image content from videos ----
        List<Document> documentList = result.getDocumentList();
        if ("debug".equals(req.get("diversity", ""))) {
            printfDoc(context, documentList, "document_list");
        }

        List<Document> articleList = new ArrayList<>();
        List<Document> videoList = new ArrayList<>();
        splitVideo(documentList, articleList, videoList);
        if ("debug".equals(req.get("diversity", ""))) {
            printfDoc(context, articleList, "article_list");
            printfDoc(context, videoList, "video_list");
        }

        List<Document> articleResultList = new ArrayList<>();
        List<Document> videoResultList = new ArrayList<>();
        // ---- Minimum high-tier media coverage (home ncid=0 and international trending ncid=29
        // only) ----
        int diversityMediaCount = req.getInt("diversity_media_count", 0);
        if (diversityMediaCount > 0 && (param.ncid == NCID_CHN_HOT
                || param.ncid == NCID_INTL_HOT)) {
            specialAttributeDiversity(req, articleList, articleResultList, param, NEWS_MEDIA_LEVEL);
        }

        // ---- Text/image diversity reranking ----
        diversity(articleList, articleResultList, param);
        // ---- Video diversity reranking ----
        String needVideoDiversity = req.get("need_video_diversity", "true");
        if ("true".equals(needVideoDiversity)) {
            diversity(videoList, videoResultList, param);
        } else {
            videoResultList.addAll(videoList);
        }

        if ("debug".equals(req.get("diversity", ""))) {
            printfDoc(context, articleResultList, "article_result_list");
            printfDoc(context, videoResultList, "video_result_list");
        }

        // ---- Merge results: text/image content first, followed by videos ----
        documentList.clear();
        documentList.addAll(articleResultList);
        documentList.addAll(videoResultList);
        if ("debug".equals(req.get("diversity", ""))) {
            printfDoc(context, documentList, "document_list");
        }

        // ---- Deduplicate publishers in the top section ----
        cleanTopPublisherDoc(context, result, false);

        return 0;
    }
}
