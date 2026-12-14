package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.plan.entity.ExternalPlatform;
import com.mian02.campus.module.plan.mapper.ExternalPlatformMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 外部学习平台（复刻 Python app/api/external_platform.py 的 9 个端点）：
 * 目录、URL 校验、学生自建/停用平台、管理端 CRUD。
 */
@Service
@RequiredArgsConstructor
public class ExternalPlatformService {

    private final ExternalPlatformMapper platformMapper;

    // ==================== 目录 / 校验 ====================

    public Map<String, Object> catalog() {
        List<Map<String, Object>> metrics = new ArrayList<>();
        for (Map.Entry<String, String> e : PlatformCatalog.METRIC_LABELS.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", e.getKey());
            m.put("label", e.getValue());
            metrics.add(m);
        }
        List<Map<String, Object>> categories = new ArrayList<>();
        for (Map.Entry<String, String> e : PlatformCatalog.CATEGORY_LABELS.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", e.getKey());
            m.put("label", e.getValue());
            categories.add(m);
        }
        List<Map<String, Object>> platforms = new ArrayList<>();
        for (PlatformCatalog.Spec spec : PlatformCatalog.PLATFORM_SPECS) {
            platforms.add(PlatformCatalog.specOut(spec));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metrics", metrics);
        out.put("categories", categories);
        out.put("platforms", platforms);
        return out;
    }

    public Map<String, Object> validateUrl(int userId, Map<String, Object> body) {
        String url = requireUrl(body.get("url"), 1000);
        PlatformCatalog.UrlCheck check = PlatformCatalog.normalizeUrl(url);
        Map<String, Object> out = new LinkedHashMap<>();
        if (check.error() != null || check.normalized() == null || check.host() == null) {
            out.put("supported", false);
            out.put("normalized_url", null);
            out.put("match_type", null);
            out.put("reason", check.error() == null || check.error().isEmpty() ? "网址格式不正确" : check.error());
            out.put("can_add_manual", false);
            return out;
        }
        ExternalPlatform existing = matchExisting(userId, check.host());
        if (existing != null) {
            out.put("supported", true);
            out.put("normalized_url", check.normalized());
            out.put("match_type", "existing");
            out.put("reason", "平台已收录，可直接使用");
            out.put("can_add_manual", false);
            out.put("matched_platform", serialize(existing));
            out.put("metrics", PlatformCatalog.parseMetrics(existing.getMetrics()));
            return out;
        }
        PlatformCatalog.Spec spec = PlatformCatalog.matchSpec(check.host());
        if (spec != null) {
            out.put("supported", true);
            out.put("normalized_url", check.normalized());
            out.put("match_type", "catalog");
            out.put("reason", "目录已支持该平台，可添加后使用");
            out.put("can_add_manual", false);
            out.put("spec", PlatformCatalog.specOut(spec));
            out.put("metrics", PlatformCatalog.specMetrics(spec));
            return out;
        }
        out.put("supported", false);
        out.put("normalized_url", check.normalized());
        out.put("match_type", null);
        out.put("reason", "目录暂未收录该平台，可添加为自定义平台并手动记录");
        out.put("can_add_manual", true);
        out.put("metrics", new ArrayList<>(List.of("minutes", "count", "score", "times")));
        return out;
    }

    // ==================== 学生端 ====================

    public Map<String, Object> addMyPlatform(int userId, Map<String, Object> body) {
        String url = requireUrl(body.get("url"), 1000);
        String reqName = optionalString(body.get("name"), 100, "name");
        boolean allowManual = Boolean.TRUE.equals(body.get("allow_manual"));
        PlatformCatalog.UrlCheck check = PlatformCatalog.normalizeUrl(url);
        if (check.error() != null || check.normalized() == null || check.host() == null) {
            throw BizException.badRequest(check.error() == null || check.error().isEmpty() ? "网址格式不正确" : check.error());
        }
        String normalized = check.normalized();
        String host = check.host();

        ExternalPlatform existing = matchExisting(userId, host);
        if (existing != null) {
            return serialize(existing);
        }

        PlatformCatalog.Spec spec = PlatformCatalog.matchSpec(host);
        if (spec != null) {
            ExternalPlatform sameName = platformMapper.selectOne(new LambdaQueryWrapper<ExternalPlatform>()
                    .eq(ExternalPlatform::getName, spec.name).last("LIMIT 1"));
            if (sameName != null) {
                if (sameName.getOwnerId() != null && sameName.getOwnerId().intValue() == userId) {
                    if (!Boolean.TRUE.equals(sameName.getEnabled())) {
                        sameName.setEnabled(true);
                        platformMapper.updateById(sameName);
                    }
                    return serialize(platformMapper.selectById(sameName.getId()));
                }
                if (!Boolean.TRUE.equals(sameName.getEnabled())) {
                    throw BizException.badRequest("该平台已停用，请联系管理员");
                }
                if (sameName.getOwnerId() == null) {
                    return serialize(sameName);
                }
                throw BizException.conflict("该平台名称已被其他学生占用，请联系管理员");
            }
            ExternalPlatform row = matchStudentRow(userId, host, spec.name);
            if (row != null) {
                row.setEnabled(true);
                if (row.getDeepLink() == null || row.getDeepLink().isEmpty()) {
                    row.setDeepLink(normalized);
                }
                platformMapper.updateById(row);
                return serialize(platformMapper.selectById(row.getId()));
            }
            ExternalPlatform created = new ExternalPlatform();
            created.setName(spec.name);
            created.setDomain(host);
            created.setCategory(spec.category);
            created.setDeepLink(spec.deepLink);
            created.setDescription(spec.description);
            created.setRequiresLogin(true);
            created.setEnabled(true);
            created.setSortOrder(900);
            created.setOwnerId(userId);
            created.setConnectorKey(spec.key);
            created.setDataMode(spec.dataMode == null ? "manual" : spec.dataMode);
            created.setMetrics(String.join(",", PlatformCatalog.specMetrics(spec)));
            created.setIsCustom(false);
            platformMapper.insert(created);
            return serialize(platformMapper.selectById(created.getId()));
        }

        if (!allowManual) {
            throw BizException.badRequest("目录暂未收录该平台；如需手动记录，请勾选“作为自定义平台”");
        }
        String name = reqName == null ? "" : reqName.strip();
        if (name.isEmpty()) {
            name = host;
        }
        if (name.length() > 100) {
            name = name.substring(0, 100);
        }
        ExternalPlatform same = platformMapper.selectOne(new LambdaQueryWrapper<ExternalPlatform>()
                .eq(ExternalPlatform::getName, name).last("LIMIT 1"));
        if (same != null) {
            throw BizException.badRequest("平台名称已存在，请换一个名称");
        }
        ExternalPlatform row = matchStudentRow(userId, host, null);
        if (row != null) {
            row.setEnabled(true);
            platformMapper.updateById(row);
            return serialize(platformMapper.selectById(row.getId()));
        }
        ExternalPlatform created = new ExternalPlatform();
        created.setName(name);
        created.setDomain(host);
        created.setCategory("other");
        created.setDeepLink(normalized);
        created.setDescription("学生自建平台，手动回填学习记录");
        created.setRequiresLogin(false);
        created.setEnabled(true);
        created.setSortOrder(910);
        created.setOwnerId(userId);
        created.setConnectorKey(null);
        created.setDataMode("manual");
        created.setMetrics("minutes,count,score,times");
        created.setIsCustom(true);
        platformMapper.insert(created);
        return serialize(platformMapper.selectById(created.getId()));
    }

    public List<Map<String, Object>> listPlatforms(int userId) {
        List<ExternalPlatform> rows = platformMapper.selectList(visibleQuery(userId)
                .eq(ExternalPlatform::getEnabled, true)
                .orderByAsc(ExternalPlatform::getSortOrder)
                .orderByAsc(ExternalPlatform::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (ExternalPlatform row : rows) {
            out.add(serialize(row));
        }
        return out;
    }

    public Map<String, Object> deleteMyPlatform(int userId, int platformId) {
        ExternalPlatform row = platformMapper.selectById(platformId);
        if (row == null || row.getOwnerId() == null || row.getOwnerId().intValue() != userId) {
            throw BizException.notFound("平台不存在或不可删除");
        }
        row.setEnabled(false);
        platformMapper.updateById(row);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    // ==================== 管理端 ====================

    public List<Map<String, Object>> adminList() {
        List<ExternalPlatform> rows = platformMapper.selectList(new LambdaQueryWrapper<ExternalPlatform>()
                .orderByAsc(ExternalPlatform::getSortOrder)
                .orderByAsc(ExternalPlatform::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (ExternalPlatform row : rows) {
            out.add(serialize(row));
        }
        return out;
    }

    public Map<String, Object> adminCreate(Map<String, Object> body) {
        AdminPlatformForm form = parseAdminForm(body);
        String name = form.name.strip();
        ExternalPlatform exists = platformMapper.selectOne(new LambdaQueryWrapper<ExternalPlatform>()
                .eq(ExternalPlatform::getName, name).last("LIMIT 1"));
        if (exists != null) {
            throw BizException.badRequest("平台名称已存在");
        }
        ExternalPlatform row = new ExternalPlatform();
        row.setName(name);
        row.setDomain(form.domain);
        row.setLogoUrl(form.logoUrl);
        row.setCategory(form.category);
        row.setDeepLink(form.deepLink);
        row.setDescription(form.description);
        row.setRequiresLogin(form.requiresLogin);
        row.setEnabled(form.enabled);
        row.setSortOrder(form.sortOrder);
        row.setOwnerId(null);
        row.setConnectorKey(form.connectorKey);
        row.setDataMode(form.dataMode == null || form.dataMode.isEmpty() ? "manual" : form.dataMode);
        row.setMetrics(String.join(",", PlatformCatalog.parseMetrics(
                form.metrics == null || form.metrics.isEmpty() ? "minutes" : form.metrics)));
        row.setIsCustom(false);
        platformMapper.insert(row);
        return serialize(platformMapper.selectById(row.getId()));
    }

    public Map<String, Object> adminUpdate(int platformId, Map<String, Object> body) {
        ExternalPlatform row = platformMapper.selectById(platformId);
        if (row == null) {
            throw BizException.notFound("平台不存在");
        }
        AdminPlatformForm form = parseAdminForm(body);
        String name = form.name.strip();
        ExternalPlatform dup = platformMapper.selectOne(new LambdaQueryWrapper<ExternalPlatform>()
                .eq(ExternalPlatform::getName, name)
                .ne(ExternalPlatform::getId, platformId)
                .last("LIMIT 1"));
        if (dup != null) {
            throw BizException.badRequest("平台名称已存在");
        }
        String connectorKey = form.connectorKey != null ? form.connectorKey : row.getConnectorKey();
        String dataMode = form.dataMode != null ? form.dataMode : row.getDataMode();
        String metrics = form.metrics != null
                ? String.join(",", PlatformCatalog.parseMetrics(form.metrics))
                : row.getMetrics();
        platformMapper.update(null, new LambdaUpdateWrapper<ExternalPlatform>()
                .eq(ExternalPlatform::getId, platformId)
                .set(ExternalPlatform::getName, name)
                .set(ExternalPlatform::getDomain, form.domain)
                .set(ExternalPlatform::getLogoUrl, form.logoUrl)
                .set(ExternalPlatform::getCategory, form.category)
                .set(ExternalPlatform::getDeepLink, form.deepLink)
                .set(ExternalPlatform::getDescription, form.description)
                .set(ExternalPlatform::getRequiresLogin, form.requiresLogin)
                .set(ExternalPlatform::getEnabled, form.enabled)
                .set(ExternalPlatform::getSortOrder, form.sortOrder)
                .set(ExternalPlatform::getConnectorKey, connectorKey)
                .set(ExternalPlatform::getDataMode, dataMode)
                .set(ExternalPlatform::getMetrics, metrics)
                .set(ExternalPlatform::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC)));
        return serialize(platformMapper.selectById(platformId));
    }

    public Map<String, Object> adminDelete(int platformId) {
        ExternalPlatform row = platformMapper.selectById(platformId);
        if (row == null) {
            throw BizException.notFound("平台不存在");
        }
        platformMapper.deleteById(platformId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    // ==================== 内部 ====================

    private LambdaQueryWrapper<ExternalPlatform> visibleQuery(int userId) {
        return new LambdaQueryWrapper<ExternalPlatform>()
                .and(w -> w.isNull(ExternalPlatform::getOwnerId)
                        .or().eq(ExternalPlatform::getOwnerId, userId));
    }

    private ExternalPlatform matchExisting(int userId, String host) {
        List<ExternalPlatform> rows = platformMapper.selectList(visibleQuery(userId)
                .last("ORDER BY (owner_id IS NULL) DESC, sort_order ASC, id ASC"));
        for (ExternalPlatform row : rows) {
            if (Boolean.TRUE.equals(row.getEnabled()) && PlatformCatalog.hostMatches(host, row.getDomain())) {
                return row;
            }
        }
        return null;
    }

    private ExternalPlatform matchStudentRow(int userId, String host, String name) {
        List<ExternalPlatform> rows = platformMapper.selectList(new LambdaQueryWrapper<ExternalPlatform>()
                .eq(ExternalPlatform::getOwnerId, userId));
        for (ExternalPlatform row : rows) {
            if (PlatformCatalog.hostMatches(host, row.getDomain())) {
                return row;
            }
            if (name != null && name.equals(row.getName())) {
                return row;
            }
        }
        return null;
    }

    private Map<String, Object> serialize(ExternalPlatform p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("name", p.getName());
        m.put("domain", p.getDomain());
        m.put("logo_url", p.getLogoUrl());
        m.put("category", p.getCategory());
        m.put("deep_link", p.getDeepLink());
        m.put("description", p.getDescription());
        m.put("requires_login", p.getRequiresLogin());
        m.put("enabled", p.getEnabled());
        m.put("sort_order", p.getSortOrder());
        m.put("owner_id", p.getOwnerId());
        m.put("connector_key", p.getConnectorKey());
        m.put("data_mode", p.getDataMode() == null || p.getDataMode().isEmpty() ? "manual" : p.getDataMode());
        m.put("metrics", PlatformCatalog.parseMetrics(p.getMetrics()));
        m.put("is_custom", p.getIsCustom());
        m.put("source", p.getOwnerId() != null && p.getOwnerId() != 0 ? "student" : "system");
        return m;
    }

    private static String requireUrl(Object raw, int max) {
        if (raw == null || !(raw instanceof String) || ((String) raw).isEmpty()) {
            throw BizException.unprocessable("url 不能为空");
        }
        String s = (String) raw;
        if (s.length() > max) {
            throw BizException.unprocessable("url 最多 " + max + " 个字符");
        }
        return s;
    }

    private static String optionalString(Object raw, int max, String field) {
        if (raw == null) {
            return null;
        }
        String s = String.valueOf(raw);
        if (s.length() > max) {
            throw BizException.unprocessable(field + " 最多 " + max + " 个字符");
        }
        return s;
    }

    private static final class AdminPlatformForm {
        String name;
        String domain;
        String logoUrl;
        String category = "other";
        String deepLink;
        String description;
        boolean requiresLogin;
        boolean enabled = true;
        int sortOrder;
        String connectorKey;
        String dataMode;
        String metrics;
    }

    private static AdminPlatformForm parseAdminForm(Map<String, Object> body) {
        AdminPlatformForm f = new AdminPlatformForm();
        Object rawName = body.get("name");
        if (rawName == null) {
            throw BizException.unprocessable("name 不能为空");
        }
        String name = String.valueOf(rawName);
        if (name.isEmpty() || name.length() > 100) {
            throw BizException.unprocessable("name 长度需在 1-100 之间");
        }
        f.name = name;
        f.domain = optionalString(body.get("domain"), 200, "domain");
        f.logoUrl = optionalString(body.get("logo_url"), 500, "logo_url");
        String category = body.get("category") == null ? "other" : String.valueOf(body.get("category"));
        if (category.length() > 30) {
            throw BizException.unprocessable("category 最多 30 个字符");
        }
        f.category = category;
        Object rawDeep = body.get("deep_link");
        if (rawDeep == null || !(rawDeep instanceof String) || ((String) rawDeep).isEmpty()) {
            throw BizException.unprocessable("deep_link 不能为空");
        }
        if (((String) rawDeep).length() > 500) {
            throw BizException.unprocessable("deep_link 最多 500 个字符");
        }
        f.deepLink = (String) rawDeep;
        f.description = body.get("description") == null ? null : String.valueOf(body.get("description"));
        f.requiresLogin = Boolean.TRUE.equals(body.get("requires_login"));
        f.enabled = body.get("enabled") == null ? true : Boolean.TRUE.equals(body.get("enabled"));
        f.sortOrder = toInt(body.get("sort_order"), 0);
        f.connectorKey = optionalString(body.get("connector_key"), 50, "connector_key");
        f.dataMode = optionalString(body.get("data_mode"), 20, "data_mode");
        f.metrics = optionalString(body.get("metrics"), 120, "metrics");
        return f;
    }

    private static int toInt(Object o, int def) {
        if (o == null) {
            return def;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return (int) Double.parseDouble(String.valueOf(o).trim());
        } catch (Exception e) {
            return def;
        }
    }
}
