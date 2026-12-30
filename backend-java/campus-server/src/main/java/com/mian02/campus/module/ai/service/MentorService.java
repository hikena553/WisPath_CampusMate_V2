package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.ai.entity.MentorPromptVersion;
import com.mian02.campus.module.ai.entity.MentorScene;
import com.mian02.campus.module.ai.mapper.MentorPromptVersionMapper;
import com.mian02.campus.module.ai.mapper.MentorSceneMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * AI 成长导师场景配置（对应 Python app/api/mentor.py）：
 * 学生读取启用场景；管理员维护场景与提示词版本（空库自动写入 4 个默认场景）。
 */
@Service
@RequiredArgsConstructor
public class MentorService {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** 默认场景：key, title, description, glyph, color, tint, prompt（与 Python DEFAULT_SCENES 逐字一致）。 */
    private static final String[][] DEFAULT_SCENES = {
            {"plan", "学习规划", "结合画像制定阶段计划", "规", "#4d6bfe", "#eef2ff",
                    "结合我的成长画像、课程和学习情况，帮我制定一份可执行的学习规划，并拆成阶段任务。"},
            {"major", "专业学习", "课程重点与学习路径", "专", "#16a34a", "#ecfdf3",
                    "结合我的专业和本学期课程，帮我梳理专业学习重点、推荐学习资源，并给出每周安排。"},
            {"career", "就业升学", "就业/考研方向与准备", "职", "#d97706", "#fffaeb",
                    "结合我的成长档案和成绩，帮我分析适合的就业或考研方向，并给出从现在开始的准备路线。"},
            {"competition", "竞赛论文", "机会筛选与准备步骤", "赛", "#7c5cff", "#f3efff",
                    "根据我的技能和项目经历，帮我筛选适合的竞赛或论文机会，并给出准备步骤。"},
    };

    private final MentorSceneMapper sceneMapper;
    private final MentorPromptVersionMapper versionMapper;

    private static LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC).withNano(0);
    }

    private static String iso(LocalDateTime value) {
        return value == null ? null : value.format(ISO);
    }

    /** 空库时写入默认场景，保证中文按 utf8mb4 落库。 */
    public void ensureDefaults() {
        Long count = sceneMapper.selectCount(new LambdaQueryWrapper<MentorScene>());
        if (count != null && count > 0) {
            return;
        }
        LocalDateTime now = utcNow();
        for (int i = 0; i < DEFAULT_SCENES.length; i++) {
            String[] d = DEFAULT_SCENES[i];
            MentorScene scene = new MentorScene();
            scene.setKey(d[0]);
            scene.setTitle(d[1]);
            scene.setDescription(d[2]);
            scene.setGlyph(d[3]);
            scene.setColor(d[4]);
            scene.setTint(d[5]);
            scene.setPrompt(d[6]);
            scene.setEnabled(true);
            scene.setSortOrder(i);
            scene.setVersion(1);
            scene.setCreatedAt(now);
            scene.setUpdatedAt(now);
            sceneMapper.insert(scene);
        }
    }

    private static Map<String, Object> serialize(MentorScene s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", s.getId());
        out.put("key", s.getKey());
        out.put("title", s.getTitle());
        out.put("description", s.getDescription());
        out.put("glyph", s.getGlyph());
        out.put("color", s.getColor());
        out.put("tint", s.getTint());
        out.put("prompt", s.getPrompt());
        out.put("knowledge_categories", s.getKnowledgeCategories());
        out.put("enabled", Boolean.TRUE.equals(s.getEnabled()));
        out.put("sort_order", s.getSortOrder());
        out.put("version", s.getVersion());
        out.put("updated_at", iso(s.getUpdatedAt()));
        return out;
    }

    // ==================== 学生端 ====================

    public List<Map<String, Object>> listEnabled() {
        ensureDefaults();
        List<MentorScene> rows = sceneMapper.selectList(new LambdaQueryWrapper<MentorScene>()
                .eq(MentorScene::getEnabled, true)
                .orderByAsc(MentorScene::getSortOrder)
                .orderByAsc(MentorScene::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (MentorScene row : rows) {
            out.add(serialize(row));
        }
        return out;
    }

    // ==================== 管理端 ====================

    public List<Map<String, Object>> adminList() {
        ensureDefaults();
        List<MentorScene> rows = sceneMapper.selectList(new LambdaQueryWrapper<MentorScene>()
                .orderByAsc(MentorScene::getSortOrder)
                .orderByAsc(MentorScene::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (MentorScene row : rows) {
            out.add(serialize(row));
        }
        return out;
    }

    public record SceneInput(String key, String title, String description, String glyph,
                             String color, String tint, String prompt, String knowledgeCategories,
                             Boolean enabled, Integer sortOrder) {
    }

    private static String requireString(Object value, String field) {
        if (!(value instanceof String text)) {
            throw BizException.unprocessable("参数类型错误: " + field);
        }
        return text;
    }

    /** Pydantic 宽松布尔：true/false/1/0/yes/no/on/off/t/f/y/n（大小写不敏感）与 0/1。 */
    private static boolean coerceBool(Object value, String field) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (d == 1d) {
                return true;
            }
            if (d == 0d) {
                return false;
            }
            throw BizException.unprocessable("参数类型错误: " + field);
        }
        if (value instanceof String s) {
            String t = s.trim().toLowerCase(Locale.ROOT);
            if (Set.of("1", "true", "t", "yes", "y", "on").contains(t)) {
                return true;
            }
            if (Set.of("0", "false", "f", "no", "n", "off").contains(t)) {
                return false;
            }
        }
        throw BizException.unprocessable("参数类型错误: " + field);
    }

    /** Pydantic 宽松整数：整数值数字或纯数字字符串（字符串两端空白忽略）。 */
    private static int coerceInt(Object value, String field) {
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (!Double.isNaN(d) && !Double.isInfinite(d) && d == Math.rint(d)
                    && d >= Integer.MIN_VALUE && d <= Integer.MAX_VALUE) {
                return (int) d;
            }
            throw BizException.unprocessable("参数类型错误: " + field);
        }
        if (value instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException e) {
                throw BizException.unprocessable("参数类型错误: " + field);
            }
        }
        throw BizException.unprocessable("参数类型错误: " + field);
    }

    private static SceneInput parseScene(Map<String, Object> body) {
        if (body == null) {
            throw BizException.unprocessable("请求体格式错误");
        }
        if (!(body.get("key") instanceof String key)) {
            throw BizException.unprocessable("请求参数校验失败: key");
        }
        if (!(body.get("title") instanceof String title)) {
            throw BizException.unprocessable("请求参数校验失败: title");
        }
        if (!(body.get("prompt") instanceof String prompt)) {
            throw BizException.unprocessable("请求参数校验失败: prompt");
        }
        String description = body.get("description") == null ? null : requireString(body.get("description"), "description");
        // Python 端 glyph/color/tint 是非可空字符串字段：显式 null 也按校验失败处理
        String glyph = body.containsKey("glyph") ? requireString(body.get("glyph"), "glyph") : "导";
        String color = body.containsKey("color") ? requireString(body.get("color"), "color") : "#4d6bfe";
        String tint = body.containsKey("tint") ? requireString(body.get("tint"), "tint") : "#eef2ff";
        String knowledgeCategories = body.get("knowledge_categories") == null
                ? null : requireString(body.get("knowledge_categories"), "knowledge_categories");
        boolean enabled = true;
        if (body.containsKey("enabled")) {
            enabled = coerceBool(body.get("enabled"), "enabled");
        }
        int sortOrder = 0;
        if (body.containsKey("sort_order")) {
            sortOrder = coerceInt(body.get("sort_order"), "sort_order");
        }

        if (key.length() < 2 || key.length() > 30) {
            throw BizException.unprocessable("请求参数校验失败: key");
        }
        if (title.length() < 1 || title.length() > 50) {
            throw BizException.unprocessable("请求参数校验失败: title");
        }
        if (description != null && description.length() > 120) {
            throw BizException.unprocessable("请求参数校验失败: description");
        }
        if (glyph.length() > 4) {
            throw BizException.unprocessable("请求参数校验失败: glyph");
        }
        if (color.length() > 20) {
            throw BizException.unprocessable("请求参数校验失败: color");
        }
        if (tint.length() > 20) {
            throw BizException.unprocessable("请求参数校验失败: tint");
        }
        if (prompt.isEmpty()) {
            throw BizException.unprocessable("请求参数校验失败: prompt");
        }
        if (knowledgeCategories != null && knowledgeCategories.length() > 300) {
            throw BizException.unprocessable("请求参数校验失败: knowledge_categories");
        }
        return new SceneInput(key, title, description, glyph, color, tint, prompt,
                knowledgeCategories, enabled, sortOrder);
    }

    @Transactional
    public Map<String, Object> create(int adminId, Map<String, Object> body) {
        SceneInput input = parseScene(body);
        Long dup = sceneMapper.selectCount(new LambdaQueryWrapper<MentorScene>()
                .eq(MentorScene::getKey, input.key()));
        if (dup != null && dup > 0) {
            throw BizException.badRequest("场景 key 已存在");
        }
        LocalDateTime now = utcNow();
        MentorScene scene = new MentorScene();
        scene.setKey(input.key());
        scene.setTitle(input.title());
        scene.setDescription(input.description());
        scene.setGlyph(input.glyph());
        scene.setColor(input.color());
        scene.setTint(input.tint());
        scene.setPrompt(input.prompt());
        scene.setKnowledgeCategories(input.knowledgeCategories());
        scene.setEnabled(input.enabled());
        scene.setSortOrder(input.sortOrder());
        scene.setVersion(1);
        scene.setCreatedAt(now);
        scene.setUpdatedAt(now);
        sceneMapper.insert(scene);

        MentorPromptVersion version = new MentorPromptVersion();
        version.setSceneId(scene.getId());
        version.setVersion(scene.getVersion());
        version.setPrompt(scene.getPrompt());
        version.setCreatedBy(adminId);
        version.setCreatedAt(now);
        versionMapper.insert(version);
        return serialize(scene);
    }

    @Transactional
    public Map<String, Object> update(int adminId, int sceneId, Map<String, Object> body) {
        MentorScene scene = sceneMapper.selectById(sceneId);
        if (scene == null) {
            throw BizException.notFound("场景不存在");
        }
        SceneInput input = parseScene(body);
        Long dup = sceneMapper.selectCount(new LambdaQueryWrapper<MentorScene>()
                .eq(MentorScene::getKey, input.key())
                .ne(MentorScene::getId, sceneId));
        if (dup != null && dup > 0) {
            throw BizException.badRequest("场景 key 已存在");
        }
        String oldPrompt = scene.getPrompt() == null ? "" : scene.getPrompt().trim();
        boolean promptChanged = !(input.prompt() == null ? "" : input.prompt().trim()).equals(oldPrompt);
        LocalDateTime now = utcNow();
        scene.setKey(input.key());
        scene.setTitle(input.title());
        scene.setDescription(input.description());
        scene.setGlyph(input.glyph());
        scene.setColor(input.color());
        scene.setTint(input.tint());
        scene.setPrompt(input.prompt());
        scene.setKnowledgeCategories(input.knowledgeCategories());
        scene.setEnabled(input.enabled());
        scene.setSortOrder(input.sortOrder());
        if (promptChanged) {
            int current = scene.getVersion() == null ? 1 : scene.getVersion();
            scene.setVersion(current + 1);
        }
        scene.setUpdatedAt(now);
        sceneMapper.updateById(scene);

        if (promptChanged) {
            MentorPromptVersion version = new MentorPromptVersion();
            version.setSceneId(scene.getId());
            version.setVersion(scene.getVersion());
            version.setPrompt(scene.getPrompt());
            version.setCreatedBy(adminId);
            version.setCreatedAt(now);
            versionMapper.insert(version);
        }
        return serialize(scene);
    }

    @Transactional
    public Map<String, Object> delete(int sceneId) {
        MentorScene scene = sceneMapper.selectById(sceneId);
        if (scene == null) {
            throw BizException.notFound("场景不存在");
        }
        versionMapper.delete(new LambdaQueryWrapper<MentorPromptVersion>()
                .eq(MentorPromptVersion::getSceneId, sceneId));
        sceneMapper.deleteById(sceneId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", "已删除");
        return out;
    }

    public List<Map<String, Object>> versions(int sceneId) {
        if (sceneMapper.selectById(sceneId) == null) {
            throw BizException.notFound("场景不存在");
        }
        List<MentorPromptVersion> rows = versionMapper.selectList(
                new LambdaQueryWrapper<MentorPromptVersion>()
                        .eq(MentorPromptVersion::getSceneId, sceneId)
                        .orderByDesc(MentorPromptVersion::getVersion));
        List<Map<String, Object>> out = new ArrayList<>();
        for (MentorPromptVersion r : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", r.getId());
            item.put("version", r.getVersion());
            item.put("prompt", r.getPrompt());
            item.put("created_by", r.getCreatedBy());
            item.put("created_at", iso(r.getCreatedAt()));
            out.add(item);
        }
        return out;
    }
}
