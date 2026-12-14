package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.ai.dto.AgentCreateRequest;
import com.mian02.campus.module.ai.dto.AgentUpdateRequest;
import com.mian02.campus.module.ai.entity.AgentDefinition;
import com.mian02.campus.module.ai.entity.AgentPromptVersion;
import com.mian02.campus.module.ai.entity.AgentRun;
import com.mian02.campus.module.ai.mapper.AgentDefinitionMapper;
import com.mian02.campus.module.ai.mapper.AgentPromptVersionMapper;
import com.mian02.campus.module.ai.mapper.AgentRunMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 管理端 AI 服务：Agent 配置、提示词版本回滚、调用记录（复刻 Python app/api/admin/agents.py） */
@Service
@RequiredArgsConstructor
public class AdminAgentsService {

    private static final Pattern CODE_RE = Pattern.compile("[a-z][a-z0-9_]{1,29}");

    private final AgentRegistryService registry;
    private final AgentDefinitionMapper agentMapper;
    private final AgentPromptVersionMapper versionMapper;
    private final AgentRunMapper runMapper;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;

    public List<Map<String, Object>> listAgents() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentDefinition a : registry.listAgents(false)) {
            out.add(toOut(a));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> createAgent(AgentCreateRequest body, int adminId) {
        String code = (body.getCode() == null ? "" : body.getCode().trim().toLowerCase(Locale.ROOT));
        if (!CODE_RE.matcher(code).matches()) {
            throw BizException.badRequest("Agent Key 需以小写字母开头，仅含小写字母、数字和下划线，长度 2-30");
        }
        String name = body.getName() == null ? "" : body.getName().trim();
        String prompt = body.getSystemPrompt() == null ? "" : body.getSystemPrompt().trim();
        if (name.isEmpty() || prompt.isEmpty()) {
            throw BizException.badRequest("名称和系统提示词不能为空");
        }
        if (agentMapper.selectCount(new LambdaQueryWrapper<AgentDefinition>().eq(AgentDefinition::getCode, code)) > 0) {
            throw BizException.conflict("Agent Key 已存在");
        }
        String toolsJson = null;
        if (body.getToolsJson() != null && !body.getToolsJson().trim().isEmpty()) {
            try {
                Object parsed = objectMapper.readValue(body.getToolsJson(), Object.class);
                if (!(parsed instanceof List<?> list)) {
                    throw BizException.badRequest("可用工具必须是 JSON 数组");
                }
                for (Object x : list) {
                    if (!(x instanceof String)) {
                        throw BizException.badRequest("可用工具必须是字符串 JSON 数组");
                    }
                }
                toolsJson = objectMapper.writeValueAsString(list);
            } catch (BizException e) {
                throw e;
            } catch (Exception e) {
                throw BizException.badRequest("可用工具必须是 JSON 数组");
            }
        }
        int sortOrder;
        if (body.getSortOrder() != null) {
            sortOrder = Math.max(0, body.getSortOrder());
        } else {
            // Python: sort_order = max(sort_order) + 1
            Integer max = 0;
            for (AgentDefinition a : agentMapper.selectList(new LambdaQueryWrapper<AgentDefinition>()
                    .select(AgentDefinition::getSortOrder))) {
                if (a.getSortOrder() != null && a.getSortOrder() > max) {
                    max = a.getSortOrder();
                }
            }
            sortOrder = max + 1;
        }
        AgentDefinition agent = new AgentDefinition();
        agent.setCode(code);
        agent.setName(name);
        agent.setDescription(emptyToNull(body.getDescription()));
        agent.setSystemPrompt("");
        agent.setToolsJson(toolsJson);
        agent.setKnowledgeCategories(emptyToNull(body.getKnowledgeCategories()));
        agent.setTriggerKeywords(emptyToNull(body.getTriggerKeywords()));
        agent.setModel(emptyToNull(body.getModel()));
        double temp = body.getTemperature() == null ? 0.5 : body.getTemperature();
        if (temp < 0 || temp > 2) {
            throw BizException.unprocessable("temperature 需在 0-2 之间");
        }
        int maxTokens = body.getMaxTokens() == null ? 2600 : body.getMaxTokens();
        if (maxTokens < 256 || maxTokens > 16000) {
            throw BizException.unprocessable("max_tokens 需在 256-16000 之间");
        }
        agent.setTemperature((float) temp);
        agent.setMaxTokens(maxTokens);
        agent.setIsRouter(false);
        agent.setEnabled(body.getEnabled() == null || body.getEnabled());
        agent.setSortOrder(sortOrder);
        agentMapper.insert(agent);
        registry.savePrompt(agent, prompt, adminId);
        return toOut(agentMapper.selectById(agent.getId()));
    }

    @Transactional
    public void deleteAgent(String code) {
        if (AgentRegistryService.BUILTIN_CODES.contains(code)) {
            throw BizException.badRequest("内置 Agent 不可删除");
        }
        AgentDefinition agent = findAgent(code);
        if (agent == null) {
            throw BizException.notFound("Agent 不存在");
        }
        if (Boolean.TRUE.equals(agent.getIsRouter())) {
            throw BizException.badRequest("主控 Agent 不可删除");
        }
        versionMapper.delete(new LambdaQueryWrapper<AgentPromptVersion>().eq(AgentPromptVersion::getAgentCode, code));
        agentMapper.deleteById(agent.getId());
    }

    @Transactional
    public Map<String, Object> updateAgent(String code, AgentUpdateRequest body, int adminId) {
        AgentDefinition agent = registry.getAgent(code);
        if (agent == null) {
            throw BizException.notFound("Agent 不存在");
        }
        if (body.getSystemPrompt() != null) {
            registry.savePrompt(agent, body.getSystemPrompt(), adminId);
        }
        if (body.getName() != null) agent.setName(body.getName());
        if (body.getDescription() != null) agent.setDescription(body.getDescription());
        if (body.getToolsJson() != null) agent.setToolsJson(body.getToolsJson());
        if (body.getKnowledgeCategories() != null) agent.setKnowledgeCategories(body.getKnowledgeCategories());
        if (body.getTriggerKeywords() != null) agent.setTriggerKeywords(body.getTriggerKeywords());
        if (body.getModel() != null) agent.setModel(body.getModel());
        if (body.getTemperature() != null) agent.setTemperature(body.getTemperature().floatValue());
        if (body.getMaxTokens() != null) agent.setMaxTokens(body.getMaxTokens());
        if (body.getEnabled() != null) agent.setEnabled(body.getEnabled());
        if (body.getSortOrder() != null) agent.setSortOrder(body.getSortOrder());
        agentMapper.updateById(agent);
        return toOut(agentMapper.selectById(agent.getId()));
    }

    public List<Map<String, Object>> listVersions(String code) {
        List<AgentPromptVersion> rows = versionMapper.selectList(new LambdaQueryWrapper<AgentPromptVersion>()
                .eq(AgentPromptVersion::getAgentCode, code)
                .orderByDesc(AgentPromptVersion::getVersion)
                .last("LIMIT 30"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentPromptVersion r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("version", r.getVersion());
            m.put("system_prompt", r.getSystemPrompt());
            m.put("created_at", r.getCreatedAt() == null ? null : r.getCreatedAt().toString());
            out.add(m);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> rollback(String code, int version, int adminId) {
        AgentDefinition agent = registry.getAgent(code);
        if (agent == null) {
            throw BizException.notFound("Agent 不存在");
        }
        AgentPromptVersion row = versionMapper.selectOne(new LambdaQueryWrapper<AgentPromptVersion>()
                .eq(AgentPromptVersion::getAgentCode, code)
                .eq(AgentPromptVersion::getVersion, version)
                .last("LIMIT 1"));
        if (row == null) {
            throw BizException.notFound("版本不存在");
        }
        registry.savePrompt(agent, row.getSystemPrompt(), adminId);
        return toOut(agentMapper.selectById(agent.getId()));
    }

    public Map<String, Object> listRunsPage(String agentCode, int days, int page, int pageSize) {
        int p = Math.max(1, page);
        int ps = Math.min(100, Math.max(1, pageSize));
        LocalDateTime since = LocalDateTime.now(ZoneOffset.UTC).minusDays(clampDays(days));
        LambdaQueryWrapper<AgentRun> q = runQuery(agentCode, since);
        long total = runMapper.selectCount(q);
        q.orderByDesc(AgentRun::getCreatedAt).last("LIMIT " + ps + " OFFSET " + ((p - 1) * ps));
        List<AgentRun> rows = runMapper.selectList(q);
        List<Map<String, Object>> items = runOutList(rows);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total);
        out.put("page", p);
        out.put("page_size", ps);
        return out;
    }

    public List<Map<String, Object>> listRuns(String agentCode, int days, int limit) {
        int lim = Math.min(500, Math.max(1, limit));
        LocalDateTime since = LocalDateTime.now(ZoneOffset.UTC).minusDays(clampDays(days));
        LambdaQueryWrapper<AgentRun> q = runQuery(agentCode, since);
        q.orderByDesc(AgentRun::getCreatedAt).last("LIMIT " + lim);
        return runOutList(runMapper.selectList(q));
    }

    private LambdaQueryWrapper<AgentRun> runQuery(String agentCode, LocalDateTime since) {
        LambdaQueryWrapper<AgentRun> q = new LambdaQueryWrapper<AgentRun>().ge(AgentRun::getCreatedAt, since);
        if (agentCode != null && !agentCode.isBlank()) {
            q.eq(AgentRun::getAgentCode, agentCode);
        }
        return q;
    }

    private static int clampDays(int days) {
        return Math.max(1, Math.min(90, days));
    }

    private List<Map<String, Object>> runOutList(List<AgentRun> rows) {
        Map<Integer, String> names = new HashMap<>();
        List<Integer> ids = rows.stream().map(AgentRun::getUserId).filter(java.util.Objects::nonNull).distinct().toList();
        if (!ids.isEmpty()) {
            for (User u : userMapper.selectBatchIds(ids)) {
                names.put(u.getId(), u.getName());
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentRun r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("agent_code", r.getAgentCode());
            m.put("user_id", r.getUserId());
            m.put("user_name", names.getOrDefault(r.getUserId(), ""));
            m.put("conversation_id", r.getConversationId());
            m.put("input_text", r.getInputText());
            m.put("output_text", r.getOutputText());
            m.put("success", r.getSuccess());
            m.put("duration_ms", r.getDurationMs());
            m.put("created_at", r.getCreatedAt() == null ? null : r.getCreatedAt().toString());
            out.add(m);
        }
        return out;
    }

    private AgentDefinition findAgent(String code) {
        return agentMapper.selectOne(new LambdaQueryWrapper<AgentDefinition>()
                .eq(AgentDefinition::getCode, code).last("LIMIT 1"));
    }

    private Map<String, Object> toOut(AgentDefinition a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("code", a.getCode());
        m.put("name", a.getName());
        m.put("description", a.getDescription());
        m.put("system_prompt", a.getSystemPrompt());
        m.put("tools_json", a.getToolsJson());
        m.put("knowledge_categories", a.getKnowledgeCategories());
        m.put("trigger_keywords", a.getTriggerKeywords());
        m.put("model", a.getModel());
        m.put("temperature", a.getTemperature());
        m.put("max_tokens", a.getMaxTokens());
        m.put("is_router", a.getIsRouter());
        m.put("is_builtin", AgentRegistryService.BUILTIN_CODES.contains(a.getCode()));
        m.put("enabled", a.getEnabled());
        m.put("sort_order", a.getSortOrder());
        return m;
    }

    private static String emptyToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
