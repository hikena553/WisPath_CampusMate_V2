package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.module.ai.entity.AgentDefinition;
import com.mian02.campus.module.ai.entity.AgentPromptVersion;
import com.mian02.campus.module.ai.mapper.AgentDefinitionMapper;
import com.mian02.campus.module.ai.mapper.AgentPromptVersionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 多 Agent 定义注册表（复刻 Python app/services/agent_registry.py）：
 * 默认 5 个 Agent（master/planner/resource/career/growth）、提示词版本保存、关键词/工具解析。
 */
@Service
@RequiredArgsConstructor
public class AgentRegistryService {

    public static final List<Map<String, Object>> DEFAULT_AGENTS = List.of(
            defaultAgent("master", "主控 Agent", "分析学生意图、分派子 Agent、整合最终回答",
                    "你是绵小城的主控 Agent。你的职责不是直接回答业务细节，而是：\n"
                            + "1) 判断学生问题涉及哪些领域（学习规划/资源推荐/专业发展/成长反馈）；\n"
                            + "2) 把任务分派给对应子 Agent；\n"
                            + "3) 把子 Agent 的结论整合成一段连贯、可执行的中文回答。\n"
                            + "不要编造子 Agent 没有提供的事实。",
                    List.of(), "", true, 0),
            defaultAgent("planner", "学习规划 Agent", "目标分析、计划生成、任务拆解、计划调整",
                    "你是学习规划 Agent。请结合学生专业、年级、画像、课程与已有计划，"
                            + "把目标拆成阶段与可执行任务；给出时间安排、优先级与检查点。"
                            + "如果学生还没有计划，先给出 4-8 周的阶段框架，再说明如何在系统中一键生成。",
                    List.of("query_profile_overview", "query_plan_overview", "query_plan_stages",
                            "submit_plan_stage", "query_schedule", "analyze_schedule"),
                    "计划,规划,目标,任务,学习安排,阶段,拆解,周计划", false, 1),
            defaultAgent("resource", "资源推荐 Agent", "资源检索、筛选、个性化推荐",
                    "你是资源推荐 Agent。请根据学生专业、年级、技能兴趣与当前问题，"
                            + "从资源库、知识库与社区中筛选最相关的学习资源；说明推荐理由、"
                            + "使用顺序与预计投入时间。优先推荐管理员已发布资源。",
                    List.of("query_resources", "query_knowledge", "query_community_posts", "query_study_room"),
                    "资源,资料,课程,教材,书,视频,教程,网站,推荐学习,收藏", false, 2),
            defaultAgent("career", "专业发展 Agent", "专业方向、就业、考研、考公与职业发展建议",
                    "你是专业发展 Agent。请结合学生专业、年级、成绩、项目经历与目标，"
                            + "分析适合的就业/考研/考公方向，给出能力差距、准备路线与时间节点。"
                            + "建议要具体到可执行行动，不要泛泛而谈。",
                    List.of("query_profile_overview", "query_grades", "analyze_grades",
                            "query_resources", "query_portfolio"),
                    "就业,考研,考公,公务员,实习,简历,面试,职业,方向,岗位,升学", false, 3),
            defaultAgent("growth", "成长反馈 Agent", "学习状态、任务完成情况与成长建议",
                    "你是成长反馈 Agent。请基于学生画像、计划完成率、打卡、成绩与学习记录，"
                            + "分析当前成长状态、执行偏差与风险信号，给出 2-3 条最重要的改进建议。"
                            + "先给结论，再给依据，语气务实、不空泛。",
                    List.of("analyze_growth", "query_profile_overview", "query_plan_overview",
                            "query_plan_stages", "query_grades", "analyze_grades"),
                    "成长,完成情况,完成率,进度,状态,反馈,打卡,坚持,效率", false, 4)
    );

    public static final Set<String> BUILTIN_CODES = Set.of("master", "planner", "resource", "career", "growth");

    private final AgentDefinitionMapper agentMapper;
    private final AgentPromptVersionMapper versionMapper;
    private final ObjectMapper objectMapper;

    private static Map<String, Object> defaultAgent(String code, String name, String description, String prompt,
                                                    List<String> tools, String keywords, boolean isRouter, int sort) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", name);
        m.put("description", description);
        m.put("system_prompt", prompt);
        m.put("tools", tools);
        m.put("trigger_keywords", keywords);
        m.put("is_router", isRouter);
        m.put("sort_order", sort);
        return m;
    }

    /** 空库时写入默认 Agent；已存在的不覆盖管理端修改 */
    @Transactional
    public void ensureDefaults() {
        Set<String> existing = new LinkedHashSet<>();
        for (AgentDefinition a : agentMapper.selectList(new LambdaQueryWrapper<AgentDefinition>().select(AgentDefinition::getCode))) {
            existing.add(a.getCode());
        }
        boolean changed = false;
        for (Map<String, Object> item : DEFAULT_AGENTS) {
            String code = (String) item.get("code");
            if (existing.contains(code)) {
                continue;
            }
            AgentDefinition a = new AgentDefinition();
            a.setCode(code);
            a.setName((String) item.get("name"));
            a.setDescription((String) item.get("description"));
            a.setSystemPrompt((String) item.get("system_prompt"));
            try {
                a.setToolsJson(objectMapper.writeValueAsString(item.get("tools")));
            } catch (Exception e) {
                a.setToolsJson("[]");
            }
            String kw = (String) item.get("trigger_keywords");
            a.setTriggerKeywords(kw == null || kw.isBlank() ? null : kw);
            a.setIsRouter(Boolean.TRUE.equals(item.get("is_router")));
            a.setSortOrder((Integer) item.get("sort_order"));
            a.setEnabled(true);
            agentMapper.insert(a);
            changed = true;
        }
        // 默认数据已存在时无需额外提交（事务管理）
    }

    public List<AgentDefinition> listAgents(boolean enabledOnly) {
        ensureDefaults();
        LambdaQueryWrapper<AgentDefinition> q = new LambdaQueryWrapper<>();
        if (enabledOnly) {
            q.eq(AgentDefinition::getEnabled, true);
        }
        q.orderByAsc(AgentDefinition::getSortOrder).orderByAsc(AgentDefinition::getId);
        return agentMapper.selectList(q);
    }

    public AgentDefinition getAgent(String code) {
        ensureDefaults();
        return agentMapper.selectOne(new LambdaQueryWrapper<AgentDefinition>()
                .eq(AgentDefinition::getCode, code).last("LIMIT 1"));
    }

    public List<String> triggerKeywords(AgentDefinition agent) {
        String raw = agent.getTriggerKeywords() == null ? "" : agent.getTriggerKeywords().trim();
        if (raw.isEmpty()) {
            return List.of();
        }
        for (String sep : new String[]{"，", "、", ";", "；", "\n"}) {
            raw = raw.replace(sep, ",");
        }
        Set<String> out = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String w = part.trim();
            if (!w.isEmpty()) {
                out.add(w);
            }
        }
        return new ArrayList<>(out);
    }

    public List<String> toolNames(AgentDefinition agent) {
        if (agent.getToolsJson() == null || agent.getToolsJson().isBlank()) {
            return null;
        }
        try {
            Object data = objectMapper.readValue(agent.getToolsJson(), Object.class);
            if (!(data instanceof List<?> list)) {
                return null;
            }
            List<String> out = new ArrayList<>();
            for (Object x : list) {
                out.add(String.valueOf(x));
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** 更新提示词并保留版本；相同内容不重复生成版本 */
    @Transactional
    public void savePrompt(AgentDefinition agent, String prompt, Integer createdBy) {
        String trimmed = prompt == null ? "" : prompt.trim();
        String current = agent.getSystemPrompt() == null ? "" : agent.getSystemPrompt().trim();
        if (trimmed.isEmpty() || trimmed.equals(current)) {
            return;
        }
        agent.setSystemPrompt(trimmed);
        AgentPromptVersion last = versionMapper.selectOne(new LambdaQueryWrapper<AgentPromptVersion>()
                .eq(AgentPromptVersion::getAgentCode, agent.getCode())
                .orderByDesc(AgentPromptVersion::getVersion).last("LIMIT 1"));
        AgentPromptVersion v = new AgentPromptVersion();
        v.setAgentCode(agent.getCode());
        v.setVersion(last == null ? 1 : last.getVersion() + 1);
        v.setSystemPrompt(trimmed);
        v.setCreatedBy(createdBy);
        versionMapper.insert(v);
        agentMapper.updateById(agent);
    }
}
