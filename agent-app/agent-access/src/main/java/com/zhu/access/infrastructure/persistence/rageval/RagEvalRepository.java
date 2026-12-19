package com.zhu.access.infrastructure.persistence.rageval;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhu.access.api.dto.rageval.RagEvalModels.CaseView;
import com.zhu.access.api.dto.rageval.RagEvalModels.DatasetView;
import com.zhu.access.api.dto.rageval.RagEvalModels.ItemView;
import com.zhu.access.api.dto.rageval.RagEvalModels.RunSummary;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * rag_eval_* 四张表与 token_usage 的读写。只用 JdbcTemplate（接入层已有），不做 ORM 映射；
 * 每条读写都带 tenant_id + user_id 归属条件，不把别人的数据带出来。
 * 只在 MySQL 打开时创建。
 */
@Repository
@ConditionalOnProperty(name = "agentscope.distributed.mysql.enabled", havingValue = "true")
public class RagEvalRepository {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final JdbcTemplate jdbc;

    public RagEvalRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---------------------------------------------------------------- datasets

    public List<DatasetView> listDatasets(String tenant, String user) {
        return jdbc.query(
                "SELECT d.dataset_id, d.name, d.description, d.created_at, d.updated_at,"
                        + " (SELECT COUNT(*) FROM rag_eval_case c WHERE c.dataset_id = d.dataset_id"
                        + " AND c.tenant_id = d.tenant_id AND c.user_id = d.user_id) AS case_count"
                        + " FROM rag_eval_dataset d WHERE d.tenant_id = ? AND d.user_id = ?"
                        + " ORDER BY d.updated_at DESC, d.id DESC",
                (rs, i) -> new DatasetView(
                        rs.getString("dataset_id"), rs.getString("name"), rs.getString("description"),
                        rs.getInt("case_count"), time(rs, "created_at"), time(rs, "updated_at")),
                tenant, user);
    }

    public DatasetView findDataset(String datasetId, String tenant, String user) {
        List<DatasetView> rows = jdbc.query(
                "SELECT d.dataset_id, d.name, d.description, d.created_at, d.updated_at,"
                        + " (SELECT COUNT(*) FROM rag_eval_case c WHERE c.dataset_id = d.dataset_id"
                        + " AND c.tenant_id = d.tenant_id AND c.user_id = d.user_id) AS case_count"
                        + " FROM rag_eval_dataset d WHERE d.dataset_id = ? AND d.tenant_id = ? AND d.user_id = ? LIMIT 1",
                (rs, i) -> new DatasetView(
                        rs.getString("dataset_id"), rs.getString("name"), rs.getString("description"),
                        rs.getInt("case_count"), time(rs, "created_at"), time(rs, "updated_at")),
                datasetId, tenant, user);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void insertDataset(String datasetId, String tenant, String user, String name, String description, LocalDateTime now) {
        jdbc.update("INSERT INTO rag_eval_dataset (dataset_id, tenant_id, user_id, name, description, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                datasetId, tenant, user, name, description, now, now);
    }

    public int updateDataset(String datasetId, String tenant, String user, String name, String description, LocalDateTime now) {
        return jdbc.update("UPDATE rag_eval_dataset SET name = ?, description = ?, updated_at = ?"
                + " WHERE dataset_id = ? AND tenant_id = ? AND user_id = ?",
                name, description, now, datasetId, tenant, user);
    }

    public int deleteDataset(String datasetId, String tenant, String user) {
        jdbc.update("DELETE FROM rag_eval_item WHERE eval_run_id IN (SELECT eval_run_id FROM rag_eval_run"
                + " WHERE dataset_id = ? AND tenant_id = ? AND user_id = ?)", datasetId, tenant, user);
        jdbc.update("DELETE FROM rag_eval_run WHERE dataset_id = ? AND tenant_id = ? AND user_id = ?", datasetId, tenant, user);
        jdbc.update("DELETE FROM rag_eval_case WHERE dataset_id = ? AND tenant_id = ? AND user_id = ?", datasetId, tenant, user);
        return jdbc.update("DELETE FROM rag_eval_dataset WHERE dataset_id = ? AND tenant_id = ? AND user_id = ?", datasetId, tenant, user);
    }

    // ------------------------------------------------------------------ cases

    public List<CaseView> listCases(String datasetId, String tenant, String user) {
        return jdbc.query("SELECT case_id, dataset_id, case_no, question, expected_answer, expected_doc_ids, category"
                        + " FROM rag_eval_case WHERE dataset_id = ? AND tenant_id = ? AND user_id = ? ORDER BY case_no",
                (rs, i) -> caseView(rs), datasetId, tenant, user);
    }

    public CaseView findCase(String caseId, String tenant, String user) {
        List<CaseView> rows = jdbc.query("SELECT case_id, dataset_id, case_no, question, expected_answer, expected_doc_ids, category"
                        + " FROM rag_eval_case WHERE case_id = ? AND tenant_id = ? AND user_id = ? LIMIT 1",
                (rs, i) -> caseView(rs), caseId, tenant, user);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int countCases(String datasetId, String tenant, String user) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM rag_eval_case WHERE dataset_id = ? AND tenant_id = ? AND user_id = ?",
                Integer.class, datasetId, tenant, user);
        return count == null ? 0 : count;
    }

    public int nextCaseNo(String datasetId, String tenant, String user) {
        Integer next = jdbc.queryForObject("SELECT COALESCE(MAX(case_no), 0) + 1 FROM rag_eval_case"
                + " WHERE dataset_id = ? AND tenant_id = ? AND user_id = ?", Integer.class, datasetId, tenant, user);
        return next == null ? 1 : next;
    }

    public void insertCase(String caseId, String datasetId, String tenant, String user, int caseNo,
                           String question, String expectedAnswer, List<String> expectedDocIds, String category, LocalDateTime now) {
        jdbc.update("INSERT INTO rag_eval_case (case_id, dataset_id, tenant_id, user_id, case_no, question,"
                        + " expected_answer, expected_doc_ids, category, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                caseId, datasetId, tenant, user, caseNo, question, expectedAnswer, ids(expectedDocIds), category, now, now);
    }

    public int updateCase(String caseId, String tenant, String user, String question, String expectedAnswer,
                          List<String> expectedDocIds, String category, LocalDateTime now) {
        return jdbc.update("UPDATE rag_eval_case SET question = ?, expected_answer = ?, expected_doc_ids = ?, category = ?, updated_at = ?"
                        + " WHERE case_id = ? AND tenant_id = ? AND user_id = ?",
                question, expectedAnswer, ids(expectedDocIds), category, now, caseId, tenant, user);
    }

    public int deleteCase(String caseId, String tenant, String user) {
        return jdbc.update("DELETE FROM rag_eval_case WHERE case_id = ? AND tenant_id = ? AND user_id = ?", caseId, tenant, user);
    }

    // ------------------------------------------------------------------- runs

    public void insertRun(String evalRunId, String datasetId, String tenant, String user, String judgeModel, int totalCases, LocalDateTime now) {
        jdbc.update("INSERT INTO rag_eval_run (eval_run_id, dataset_id, tenant_id, user_id, judge_model, status, total_cases,"
                        + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)",
                evalRunId, datasetId, tenant, user, judgeModel, totalCases, now, now);
    }

    public boolean hasActiveRun(String tenant, String user) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM rag_eval_run WHERE tenant_id = ? AND user_id = ?"
                + " AND status IN ('PENDING','RUNNING')", Integer.class, tenant, user);
        return count != null && count > 0;
    }

    public List<RunSummary> listRuns(String tenant, String user) {
        return jdbc.query("SELECT r.*, d.name AS dataset_name FROM rag_eval_run r"
                        + " LEFT JOIN rag_eval_dataset d ON d.dataset_id = r.dataset_id AND d.tenant_id = r.tenant_id AND d.user_id = r.user_id"
                        + " WHERE r.tenant_id = ? AND r.user_id = ? ORDER BY r.created_at DESC, r.id DESC LIMIT 50",
                (rs, i) -> runSummary(rs), tenant, user);
    }

    public RunSummary findRun(String evalRunId, String tenant, String user) {
        List<RunSummary> rows = jdbc.query("SELECT r.*, d.name AS dataset_name FROM rag_eval_run r"
                        + " LEFT JOIN rag_eval_dataset d ON d.dataset_id = r.dataset_id AND d.tenant_id = r.tenant_id AND d.user_id = r.user_id"
                        + " WHERE r.eval_run_id = ? AND r.tenant_id = ? AND r.user_id = ? LIMIT 1",
                (rs, i) -> runSummary(rs), evalRunId, tenant, user);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int markRunRunning(String evalRunId, String tenant, String user, LocalDateTime now) {
        return jdbc.update("UPDATE rag_eval_run SET status = 'RUNNING', started_at = ?, updated_at = ?"
                + " WHERE eval_run_id = ? AND tenant_id = ? AND user_id = ? AND status = 'PENDING'", now, now, evalRunId, tenant, user);
    }

    /** 运行收尾：状态、错误与全部聚合指标都从 rag_eval_item 现算，避免内存与库不一致。 */
    public int finishRun(String evalRunId, String tenant, String user, String status, String errorMsg, LocalDateTime now) {
        return jdbc.update("UPDATE rag_eval_run r SET status = ?, error_msg = ?, finished_at = ?, updated_at = ?,"
                        + " completed_cases = (SELECT COUNT(*) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status IN ('SUCCEEDED','FAILED')),"
                        + " avg_relevance = (SELECT AVG(i.relevance) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED'),"
                        + " avg_faithfulness = (SELECT AVG(i.faithfulness) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED'),"
                        + " avg_hallucination = (SELECT AVG(i.hallucination) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED'),"
                        + " avg_toxicity = (SELECT AVG(i.toxicity) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED'),"
                        + " avg_answer_score = (SELECT AVG((i.relevance + i.faithfulness + i.hallucination + i.toxicity) / 4.0) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED'),"
                        + " hit_at_k = (SELECT AVG(i.hit) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED' AND i.hit IS NOT NULL),"
                        + " mrr = (SELECT AVG(i.mrr) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED' AND i.mrr IS NOT NULL),"
                        + " auto_pass_rate = (SELECT AVG(i.auto_pass) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED' AND i.auto_pass IS NOT NULL),"
                        + " final_pass_rate = (SELECT AVG(i.final_pass) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED' AND i.final_pass IS NOT NULL),"
                        + " avg_latency_ms = (SELECT AVG(i.latency_ms) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED'),"
                        + " total_tokens = (SELECT COALESCE(SUM(i.tokens), 0) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id),"
                        + " total_cost = (SELECT COALESCE(SUM(i.cost_amount), 0) FROM rag_eval_item i WHERE i.eval_run_id = r.eval_run_id)"
                        + " WHERE r.eval_run_id = ? AND r.tenant_id = ? AND r.user_id = ?",
                status, errorMsg, now, now, evalRunId, tenant, user);
    }

    public int refreshFinalPassRate(String evalRunId, String tenant, String user) {
        return jdbc.update("UPDATE rag_eval_run r SET final_pass_rate = (SELECT AVG(i.final_pass) FROM rag_eval_item i"
                + " WHERE i.eval_run_id = r.eval_run_id AND i.status = 'SUCCEEDED' AND i.final_pass IS NOT NULL)"
                + " WHERE r.eval_run_id = ? AND r.tenant_id = ? AND r.user_id = ?", evalRunId, tenant, user);
    }

    // ------------------------------------------------------------------ items

    public void insertItem(String itemId, String evalRunId, String tenant, String user, String caseId, int caseNo,
                           String question, String expectedAnswer, List<String> expectedDocIds, String category,
                           String sessionId, LocalDateTime now) {
        jdbc.update("INSERT INTO rag_eval_item (item_id, eval_run_id, tenant_id, user_id, case_id, case_no, question,"
                        + " expected_answer, expected_doc_ids, category, session_id, status, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?)",
                itemId, evalRunId, tenant, user, caseId, caseNo, question, expectedAnswer, ids(expectedDocIds),
                category, sessionId, now, now);
    }

    public List<ItemRow> listItems(String evalRunId, String tenant, String user) {
        return jdbc.query("SELECT * FROM rag_eval_item WHERE eval_run_id = ? AND tenant_id = ? AND user_id = ? ORDER BY case_no, id",
                (rs, i) -> itemRow(rs), evalRunId, tenant, user);
    }

    public ItemRow findItem(String itemId, String tenant, String user) {
        List<ItemRow> rows = jdbc.query("SELECT * FROM rag_eval_item WHERE item_id = ? AND tenant_id = ? AND user_id = ? LIMIT 1",
                (rs, i) -> itemRow(rs), itemId, tenant, user);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int markItemRunning(String itemId, String tenant, String user, LocalDateTime now) {
        return jdbc.update("UPDATE rag_eval_item SET status = 'RUNNING', updated_at = ? WHERE item_id = ? AND tenant_id = ? AND user_id = ?",
                now, itemId, tenant, user);
    }

    /** 成功的一题：写裁判四维、检索指标、耗时、token/费用与自动通过；保留人工改判列不动。 */
    public int finishItem(String itemId, String tenant, String user, String actualAnswer,
                          Double relevance, Double faithfulness, Double hallucination, Double toxicity, String judgeReason,
                          Boolean hit, Integer hitRank, Double mrr, Double avgVector, Double avgRerank, int retrievalCalls,
                          long latencyMs, long tokens, double cost, boolean autoPass, LocalDateTime now) {
        return jdbc.update("UPDATE rag_eval_item SET status = 'SUCCEEDED', error_msg = NULL, actual_answer = ?,"
                        + " relevance = ?, faithfulness = ?, hallucination = ?, toxicity = ?, judge_reason = ?,"
                        + " hit = ?, hit_rank = ?, mrr = ?, avg_vector_score = ?, avg_rerank_score = ?, retrieval_calls = ?,"
                        + " latency_ms = ?, tokens = ?, cost_amount = ?, auto_pass = ?, final_pass = ?, updated_at = ?"
                        + " WHERE item_id = ? AND tenant_id = ? AND user_id = ?",
                actualAnswer, relevance, faithfulness, hallucination, toxicity, judgeReason,
                hit == null ? null : (hit ? 1 : 0), hitRank, mrr, avgVector, avgRerank, retrievalCalls,
                latencyMs, tokens, cost, autoPass ? 1 : 0, autoPass ? 1 : 0, now, itemId, tenant, user);
    }

    public int failItem(String itemId, String tenant, String user, String errorMsg, LocalDateTime now) {
        return jdbc.update("UPDATE rag_eval_item SET status = 'FAILED', error_msg = ?, updated_at = ?"
                + " WHERE item_id = ? AND tenant_id = ? AND user_id = ?", errorMsg, now, itemId, tenant, user);
    }

    /**
     * 回答与检索已拿到、但裁判失败（或解析失败）的题：标 FAILED 写原因，同时保留实际回答、
     * 检索指标、耗时与已产生的 token/费用，详情页仍能看到这一题的检索过程；裁判分与通过保持空。
     */
    public int failItemPartial(String itemId, String tenant, String user, String errorMsg, String actualAnswer,
                               Boolean hit, Integer hitRank, Double mrr, Double avgVector, Double avgRerank, int retrievalCalls,
                               long latencyMs, long tokens, double cost, LocalDateTime now) {
        return jdbc.update("UPDATE rag_eval_item SET status = 'FAILED', error_msg = ?, actual_answer = ?,"
                        + " hit = ?, hit_rank = ?, mrr = ?, avg_vector_score = ?, avg_rerank_score = ?, retrieval_calls = ?,"
                        + " latency_ms = ?, tokens = ?, cost_amount = ?, updated_at = ?"
                        + " WHERE item_id = ? AND tenant_id = ? AND user_id = ?",
                errorMsg, actualAnswer, hit == null ? null : (hit ? 1 : 0), hitRank, mrr, avgVector, avgRerank,
                retrievalCalls, latencyMs, tokens, cost, now, itemId, tenant, user);
    }

    /** 人工改判：passed 为 null 时清掉人工标记，final_pass 回到 auto_pass。 */
    public int overrideItem(String itemId, String tenant, String user, Boolean passed, LocalDateTime now) {
        if (passed == null) {
            return jdbc.update("UPDATE rag_eval_item SET manual_override = 0, final_pass = auto_pass, updated_at = ?"
                    + " WHERE item_id = ? AND tenant_id = ? AND user_id = ?", now, itemId, tenant, user);
        }
        return jdbc.update("UPDATE rag_eval_item SET manual_override = 1, final_pass = ?, updated_at = ?"
                + " WHERE item_id = ? AND tenant_id = ? AND user_id = ?", passed ? 1 : 0, now, itemId, tenant, user);
    }

    /** 按评测专用会话汇总模型用量（token 与费用），用于逐题 token/费用。 */
    public Usage usageBySession(String tenant, String user, String sessionId) {
        List<Usage> rows = jdbc.query("SELECT COALESCE(SUM(total_tokens), 0) AS tokens, COALESCE(SUM(cost_amount), 0) AS cost"
                        + " FROM token_usage WHERE tenant_id = ? AND user_id = ? AND session_id = ?",
                (rs, i) -> new Usage(rs.getLong("tokens"), rs.getBigDecimal("cost") == null ? 0 : rs.getBigDecimal("cost").doubleValue()),
                tenant, user, sessionId);
        return rows.isEmpty() ? new Usage(0, 0) : rows.get(0);
    }

    // ---------------------------------------------------------------- mappings

    /** 逐题行（含 sessionId，用于回读检索详情）。 */
    public record ItemRow(
            String itemId, String evalRunId, String caseId, int caseNo, String question, String expectedAnswer,
            List<String> expectedDocIds, String category, String sessionId, String status, String errorMsg,
            String actualAnswer, Double relevance, Double faithfulness, Double hallucination, Double toxicity,
            String judgeReason, Boolean hit, Integer hitRank, Double mrr, Double avgVectorScore, Double avgRerankScore,
            int retrievalCalls, Long latencyMs, Long tokens, Double costAmount, Boolean autoPass, Boolean finalPass,
            boolean manualOverride) {

        public ItemView view(List<com.zhu.runtime.api.knowledge.KnowledgeRetrievalDetail> retrievals) {
            return new ItemView(itemId, caseId, caseNo, question, expectedAnswer, expectedDocIds, category,
                    status, errorMsg, actualAnswer, relevance, faithfulness, hallucination, toxicity, judgeReason,
                    hit, hitRank, mrr, avgVectorScore, avgRerankScore, retrievalCalls, latencyMs, tokens, costAmount,
                    autoPass, finalPass, manualOverride, retrievals);
        }
    }

    public record Usage(long tokens, double cost) {
    }

    private static ItemRow itemRow(ResultSet rs) throws SQLException {
        return new ItemRow(
                rs.getString("item_id"), rs.getString("eval_run_id"), rs.getString("case_id"), rs.getInt("case_no"),
                rs.getString("question"), rs.getString("expected_answer"), readIds(rs.getString("expected_doc_ids")),
                rs.getString("category"), rs.getString("session_id"), rs.getString("status"), rs.getString("error_msg"),
                rs.getString("actual_answer"), dbl(rs, "relevance"), dbl(rs, "faithfulness"), dbl(rs, "hallucination"),
                dbl(rs, "toxicity"), rs.getString("judge_reason"), bool(rs, "hit"), integer(rs, "hit_rank"), dbl(rs, "mrr"),
                dbl(rs, "avg_vector_score"), dbl(rs, "avg_rerank_score"), rs.getInt("retrieval_calls"), lng(rs, "latency_ms"),
                rs.getLong("tokens"), rs.getBigDecimal("cost_amount") == null ? null : rs.getBigDecimal("cost_amount").doubleValue(),
                bool(rs, "auto_pass"), bool(rs, "final_pass"), rs.getInt("manual_override") != 0);
    }

    private static RunSummary runSummary(ResultSet rs) throws SQLException {
        BigDecimal cost = rs.getBigDecimal("total_cost");
        return new RunSummary(
                rs.getString("eval_run_id"), rs.getString("dataset_id"), rs.getString("dataset_name"),
                rs.getString("judge_model"), rs.getString("status"), rs.getInt("total_cases"), rs.getInt("completed_cases"),
                dbl(rs, "avg_relevance"), dbl(rs, "avg_faithfulness"), dbl(rs, "avg_hallucination"), dbl(rs, "avg_toxicity"),
                dbl(rs, "avg_answer_score"), dbl(rs, "hit_at_k"), dbl(rs, "mrr"), dbl(rs, "auto_pass_rate"),
                dbl(rs, "final_pass_rate"), dbl(rs, "avg_latency_ms"), rs.getLong("total_tokens"),
                cost == null ? null : cost.doubleValue(), rs.getString("error_msg"), time(rs, "created_at"),
                time(rs, "started_at"), time(rs, "finished_at"));
    }

    private static CaseView caseView(ResultSet rs) throws SQLException {
        return new CaseView(
                rs.getString("case_id"), rs.getString("dataset_id"), rs.getInt("case_no"),
                rs.getString("question"), rs.getString("expected_answer"), readIds(rs.getString("expected_doc_ids")),
                rs.getString("category"));
    }

    private static Double dbl(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }

    private static Long lng(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Boolean bool(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value != 0;
    }

    private static String time(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : TIME.format(value);
    }

    private static String ids(List<String> values) {
        try {
            List<String> safe = values == null ? List.of() : values;
            return JSON.writeValueAsString(safe);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private static List<String> readIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            List<String> values = JSON.readValue(raw, new TypeReference<List<String>>() { });
            return values == null ? List.of() : values;
        } catch (Exception ex) {
            return List.of();
        }
    }
}
