package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.plan.entity.ExternalPlatform;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.PlanWorkflowEdge;
import com.mian02.campus.module.plan.entity.PlanWorkflowNode;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.mapper.ExternalPlatformMapper;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.PlanWorkflowEdgeMapper;
import com.mian02.campus.module.plan.mapper.PlanWorkflowNodeMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 个人计划工作流画布：以最终工作节点（学习计划）为根，子任务节点来自 plan_tasks，
 * 布局坐标与依赖边存 plan_workflow_nodes / plan_workflow_edges。
 * 节点点击后的推荐平台、转打卡、进度调整均复用既有目录与任务接口，避免双写。
 */
@Service
@RequiredArgsConstructor
public class PlanWorkflowService {

    private final StudyPlanMapper planMapper;
    private final PlanTaskMapper taskMapper;
    private final PlanWorkflowNodeMapper nodeMapper;
    private final PlanWorkflowEdgeMapper edgeMapper;
    private final ExternalPlatformMapper platformMapper;
    private final PlanProgressService progressService;
    private final ObjectMapper objectMapper;

    /** 画布完整数据：根 + 节点 + 依赖边 + 统计 + 推荐平台 */
    public Map<String, Object> getGraph(int userId, int planId) {
        StudyPlan plan = requirePlan(userId, planId);
        List<PlanTask> tasks = taskMapper.selectStudentTasks(userId, planId, null);
        Map<Integer, Map<String, Object>> progress = progressService.attachProgress(tasks);
        List<ExternalPlatform> catalog = platformMapper.selectList(new LambdaQueryWrapper<ExternalPlatform>()
                .eq(ExternalPlatform::getEnabled, true)
                .and(w -> w.isNull(ExternalPlatform::getOwnerId).or().eq(ExternalPlatform::getOwnerId, userId))
                .orderByAsc(ExternalPlatform::getSortOrder));

        List<PlanWorkflowNode> savedNodes = nodeMapper.selectList(new LambdaQueryWrapper<PlanWorkflowNode>()
                .eq(PlanWorkflowNode::getStudentId, userId).eq(PlanWorkflowNode::getPlanId, planId));
        Map<Integer, PlanWorkflowNode> nodeByTask = new HashMap<>();
        for (PlanWorkflowNode n : savedNodes) {
            nodeByTask.put(n.getTaskId(), n);
        }

        // 默认分层坐标：按 order_index 排布三列，保证首次进入即有可读画布
        int n = tasks.size();
        List<Map<String, Object>> nodes = new ArrayList<>();
        int done = 0, doing = 0, todo = 0;
        for (int i = 0; i < n; i++) {
            PlanTask t = tasks.get(i);
            Map<String, Object> p = progress.getOrDefault(t.getId(), Map.of());
            String status = t.getStatus() == null ? "todo" : t.getStatus().toLowerCase(Locale.ROOT);
            if ("done".equals(status)) done++;
            else if ("doing".equals(status)) doing++;
            else todo++;

            PlanWorkflowNode saved = nodeByTask.get(t.getId());
            int[] pos = saved != null
                    ? new int[]{nz(saved.getPosX()), nz(saved.getPosY())}
                    : defaultPos(i, n);

            Map<String, Object> node = new LinkedHashMap<>();
            node.put("task_id", t.getId());
            node.put("plan_id", planId);
            node.put("stage_id", t.getStageId());
            node.put("title", t.getTitle());
            node.put("description", t.getDescription());
            node.put("status", status);
            node.put("priority", lc(t.getPriority()));
            node.put("order_index", nz(t.getOrderIndex()));
            node.put("estimated_minutes", nz(t.getEstimatedMinutes()));
            node.put("tags", t.getTags());
            node.put("kind", strOr(t.getKind(), "study"));
            node.put("platform_id", t.getPlatformId());
            node.put("platform_name", p.get("platform_name"));
            node.put("metric", strOr(t.getMetric(), "minutes"));
            node.put("target_value", t.getTargetValue());
            node.put("current_value", p.getOrDefault("current_value", 0));
            node.put("progress_pct", p.getOrDefault("progress_pct", 0));
            node.put("checked_today", false);
            node.put("pos_x", pos[0]);
            node.put("pos_y", pos[1]);
            node.put("parent_id", saved == null ? null : saved.getParentId());
            node.put("recommended_platforms", recommendPlatforms(t, catalog));
            nodes.add(node);
        }

        List<PlanWorkflowEdge> savedEdges = edgeMapper.selectList(new LambdaQueryWrapper<PlanWorkflowEdge>()
                .eq(PlanWorkflowEdge::getStudentId, userId).eq(PlanWorkflowEdge::getPlanId, planId));
        List<Map<String, Object>> edges = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (!savedEdges.isEmpty()) {
            for (PlanWorkflowEdge e : savedEdges) {
                String key = e.getFromTaskId() + "->" + e.getToTaskId();
                if (seen.add(key)) {
                    edges.add(edgeMap(e.getFromTaskId(), e.getToTaskId()));
                }
            }
        } else {
            // 无自定义依赖时，按任务顺序生成默认链路
            for (int i = 0; i + 1 < n; i++) {
                int from = tasks.get(i).getId();
                int to = tasks.get(i + 1).getId();
                String key = from + "->" + to;
                if (seen.add(key)) edges.add(edgeMap(from, to));
            }
        }

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("plan_id", planId);
        root.put("title", plan.getTitle());
        root.put("objective", plan.getObjective());
        root.put("done_rate", n == 0 ? 0 : (int) Math.round(done * 100.0 / n));
        root.put("task_total", n);
        root.put("task_done", done);
        root.put("pos_x", 40);
        root.put("pos_y", 180);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("node_count", n + 1);
        stats.put("edge_count", edges.size() + (n > 0 ? 1 : 0));
        stats.put("done", done);
        stats.put("doing", doing);
        stats.put("todo", todo);
        stats.put("pending", n - done);

        return map("plan", root, "root", root, "nodes", nodes, "edges", edges, "stats", stats);
    }

    /** 批量保存节点坐标（upsert by student_id + plan_id + task_id） */
    @Transactional
    public Map<String, Object> saveNodes(int userId, Map<String, Object> body) {
        int planId = intOr(body.get("plan_id"), 0);
        requirePlan(userId, planId);
        JsonNode arr = array(body.get("nodes"));
        Set<Integer> validTaskIds = new HashSet<>();
        for (PlanTask t : taskMapper.selectStudentTasks(userId, planId, null)) {
            validTaskIds.add(t.getId());
        }
        int count = 0;
        for (JsonNode item : arr) {
            int taskId = pathInt(item, "task_id");
            if (!validTaskIds.contains(taskId)) continue;
            PlanWorkflowNode node = nodeMapper.selectOne(new LambdaQueryWrapper<PlanWorkflowNode>()
                    .eq(PlanWorkflowNode::getStudentId, userId)
                    .eq(PlanWorkflowNode::getPlanId, planId)
                    .eq(PlanWorkflowNode::getTaskId, taskId));
            if (node == null) {
                node = new PlanWorkflowNode();
                node.setStudentId(userId);
                node.setPlanId(planId);
                node.setTaskId(taskId);
            }
            node.setPosX(pathInt(item, "pos_x"));
            node.setPosY(pathInt(item, "pos_y"));
            node.setParentId(pathNullableInt(item, "parent_id"));
            if (node.getId() == null) nodeMapper.insert(node);
            else nodeMapper.updateById(node);
            count++;
        }
        return map("saved", count, "plan_id", planId);
    }

    /** 替换该计划的全部依赖边 */
    @Transactional
    public Map<String, Object> saveEdges(int userId, Map<String, Object> body) {
        int planId = intOr(body.get("plan_id"), 0);
        requirePlan(userId, planId);
        Set<Integer> validTaskIds = new HashSet<>();
        for (PlanTask t : taskMapper.selectStudentTasks(userId, planId, null)) {
            validTaskIds.add(t.getId());
        }
        edgeMapper.delete(new LambdaQueryWrapper<PlanWorkflowEdge>()
                .eq(PlanWorkflowEdge::getStudentId, userId).eq(PlanWorkflowEdge::getPlanId, planId));
        JsonNode arr = array(body.get("edges"));
        Set<String> seen = new HashSet<>();
        int count = 0;
        for (JsonNode item : arr) {
            int from = pathInt(item, "from_task_id");
            int to = pathInt(item, "to_task_id");
            if (!validTaskIds.contains(from) || !validTaskIds.contains(to) || from == to) continue;
            if (!seen.add(from + "->" + to)) continue;
            PlanWorkflowEdge e = new PlanWorkflowEdge();
            e.setStudentId(userId);
            e.setPlanId(planId);
            e.setFromTaskId(from);
            e.setToTaskId(to);
            edgeMapper.insert(e);
            count++;
        }
        return map("saved", count, "plan_id", planId);
    }

    /** 调整总体进度：按目标百分比把前 N 个任务标记为 DONE（或恢复 TODO），写回真实 plan_tasks */
    @Transactional
    public Map<String, Object> adjustProgress(int userId, int planId, Map<String, Object> body) {
        StudyPlan plan = requirePlan(userId, planId);
        int targetPct = Math.max(0, Math.min(100, intOr(body.get("progress_pct"), 0)));
        List<PlanTask> tasks = taskMapper.selectStudentTasks(userId, planId, null);
        int targetDone = (int) Math.round(tasks.size() * targetPct / 100.0);
        int currentDone = 0;
        for (PlanTask t : tasks) {
            if ("DONE".equalsIgnoreCase(t.getStatus())) currentDone++;
        }
        // 已完成数与目标不一致时，按顺序补齐或回退，保证画布进度与计划完成率一致
        if (targetDone != currentDone) {
            for (int i = 0; i < tasks.size(); i++) {
                PlanTask t = tasks.get(i);
                boolean shouldDone = i < targetDone;
                boolean isDone = "DONE".equalsIgnoreCase(t.getStatus());
                if (shouldDone && !isDone) {
                    t.setStatus("DONE");
                    taskMapper.updateById(t);
                } else if (!shouldDone && isDone) {
                    t.setStatus("TODO");
                    taskMapper.updateById(t);
                }
            }
        }
        int finalDone = 0;
        for (PlanTask t : taskMapper.selectStudentTasks(userId, planId, null)) {
            if ("DONE".equalsIgnoreCase(t.getStatus())) finalDone++;
        }
        int rate = tasks.isEmpty() ? 0 : (int) Math.round(finalDone * 100.0 / tasks.size());
        return map("plan_id", planId, "task_total", tasks.size(), "task_done", finalDone, "done_rate", rate);
    }

    /** 按任务标题/标签/分类推荐 1–3 个学习平台 */
    private List<Map<String, Object>> recommendPlatforms(PlanTask task, List<ExternalPlatform> catalog) {
        String hay = (safe(task.getTitle()) + " " + safe(task.getTags()) + " " + safe(task.getDescription()))
                .toLowerCase(Locale.ROOT);
        List<Map<String, Object>> out = new ArrayList<>();
        if (task.getPlatformId() != null) {
            for (ExternalPlatform p : catalog) {
                if (task.getPlatformId().equals(p.getId())) {
                    out.add(platformBrief(p, "已绑定"));
                    break;
                }
            }
        }
        // 关键词 -> 分类/名称命中打分
        Map<ExternalPlatform, Integer> scored = new LinkedHashMap<>();
        for (ExternalPlatform p : catalog) {
            int score = 0;
            String cat = safe(p.getCategory()).toLowerCase(Locale.ROOT);
            String name = safe(p.getName()).toLowerCase(Locale.ROOT);
            String desc = safe(p.getDescription()).toLowerCase(Locale.ROOT);
            if (hay.contains("算法") || hay.contains("刷题") || hay.contains("leetcode") || hay.contains("代码")) {
                if ("coding".equals(cat) || name.contains("力扣") || name.contains("洛谷") || name.contains("牛客")) score += 3;
            }
            if (hay.contains("英语") || hay.contains("单词") || hay.contains("口语") || hay.contains("四六级") || hay.contains("cet")) {
                if ("english".equals(cat) || "exam".equals(cat)) score += 3;
            }
            if (hay.contains("考研") || hay.contains("考试") || hay.contains("模考") || hay.contains("粉笔")) {
                if ("exam".equals(cat)) score += 3;
            }
            if (hay.contains("课程") || hay.contains("慕课") || hay.contains("视频") || hay.contains("网课")) {
                if ("mooc".equals(cat)) score += 3;
            }
            if (hay.contains("阅读") || hay.contains("读书")) {
                if ("微信读书".equals(name) || "other".equals(cat)) score += 3;
            }
            if (hay.contains("专注") || hay.contains("番茄") || hay.contains("待办")) {
                if ("task".equals(cat)) score += 3;
            }
            for (String token : name.split("[\\s·()（）]+")) {
                if (token.length() >= 2 && hay.contains(token.toLowerCase(Locale.ROOT))) score += 2;
            }
            if (desc.length() >= 2 && hay.contains(desc.substring(0, Math.min(4, desc.length())).toLowerCase(Locale.ROOT))) score += 1;
            if (score > 0) scored.put(p, score);
        }
        scored.entrySet().stream()
                .sorted(Comparator.<Map.Entry<ExternalPlatform, Integer>>comparingInt(Map.Entry::getValue).reversed())
                .limit(3)
                .forEach(e -> {
                    if (out.stream().noneMatch(m -> e.getKey().getId().equals(m.get("id")))) {
                        out.add(platformBrief(e.getKey(), "推荐"));
                    }
                });
        // 兜底：给 2 个通用平台，保证每个节点都有可跳转的学习入口
        if (out.size() < 2) {
            for (ExternalPlatform p : catalog) {
                if (out.size() >= 2) break;
                if (out.stream().anyMatch(m -> p.getId().equals(m.get("id")))) continue;
                out.add(platformBrief(p, "常用"));
            }
        }
        return out;
    }

    private static Map<String, Object> platformBrief(ExternalPlatform p, String reason) {
        return map("id", p.getId(), "name", p.getName(), "category", p.getCategory(),
                "deep_link", p.getDeepLink(), "reason", reason);
    }

    private static Map<String, Object> edgeMap(int from, int to) {
        return map("from_task_id", from, "to_task_id", to);
    }

    private static int[] defaultPos(int i, int total) {
        int cols = Math.min(3, Math.max(1, (int) Math.ceil(total / 3.0)));
        int col = i / Math.max(1, cols);
        int row = i % Math.max(1, cols);
        return new int[]{260 + col * 230, 80 + row * 120};
    }

    private StudyPlan requirePlan(int userId, int planId) {
        StudyPlan plan = planMapper.selectOne(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getId, planId).eq(StudyPlan::getStudentId, userId));
        if (plan == null) throw BizException.notFound("计划不存在");
        return plan;
    }

    private JsonNode array(Object value) {
        if (value == null) return objectMapper.createArrayNode();
        try {
            JsonNode node = value instanceof JsonNode jn ? jn : objectMapper.valueToTree(value);
            return node.isArray() ? node : objectMapper.createArrayNode();
        } catch (Exception e) {
            return objectMapper.createArrayNode();
        }
    }
    private static int pathInt(JsonNode n, String key) {
        return n.hasNonNull(key) && n.get(key).isNumber() ? n.get(key).asInt() : 0;
    }
    private static Integer pathNullableInt(JsonNode n, String key) {
        return n.hasNonNull(key) && n.get(key).isNumber() ? n.get(key).asInt() : null;
    }
    private static int intOr(Object v, int def) {
        return v instanceof Number num ? num.intValue() : def;
    }
    private static int nz(Integer v) { return v == null ? 0 : v; }
    private static String lc(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }
    private static String strOr(Object v, String def) {
        return v == null || String.valueOf(v).isBlank() ? def : String.valueOf(v);
    }
    private static String safe(String s) { return s == null ? "" : s; }
    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }
}
