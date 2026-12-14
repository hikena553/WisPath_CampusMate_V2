package com.mian02.campus.module.academic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.academic.entity.CurriculumPlan;
import com.mian02.campus.module.academic.entity.CurriculumPlanItem;
import com.mian02.campus.module.academic.mapper.CurriculumPlanItemMapper;
import com.mian02.campus.module.academic.mapper.CurriculumPlanMapper;
import com.mian02.campus.module.academic.mapper.MajorMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 培养方案维护与学分审计（复刻 Python app/api/curriculum.py + admin/curriculum.py 的 13 个端点）。
 */
@Service
@RequiredArgsConstructor
public class CurriculumService {

    private static final Set<String> VALID_TYPES = Set.of("required", "elective", "practice", "general");
    private static final Map<String, String> TYPE_MAP = Map.of(
            "必修", "required", "选修", "elective", "实践", "practice", "通识", "general");

    private final CurriculumPlanMapper planMapper;
    private final CurriculumPlanItemMapper itemMapper;
    private final MajorMapper majorMapper;
    private final UserMapper userMapper;
    private final CreditAuditService creditAudit;

    // ==================== 学生端 ====================

    public Map<String, Object> myCurriculum(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return creditAudit.buildAudit(user);
    }

    // ==================== 管理端方案 ====================

    public List<Map<String, Object>> listPlans(Integer majorId, Integer enrollYear, String status) {
        LambdaQueryWrapper<CurriculumPlan> q = new LambdaQueryWrapper<>();
        if (majorId != null && majorId != 0) {
            q.eq(CurriculumPlan::getMajorId, majorId);
        }
        if (enrollYear != null && enrollYear != 0) {
            q.eq(CurriculumPlan::getEnrollYear, enrollYear);
        }
        if (status != null && !status.isBlank()) {
            q.eq(CurriculumPlan::getStatus, status);
        }
        q.orderByDesc(CurriculumPlan::getEnrollYear).orderByAsc(CurriculumPlan::getMajorId)
                .orderByDesc(CurriculumPlan::getVersion);
        List<Map<String, Object>> out = new ArrayList<>();
        for (CurriculumPlan p : planMapper.selectList(q)) {
            out.add(serializePlan(p));
        }
        return out;
    }

    public Map<String, Object> getPlan(int planId) {
        CurriculumPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw BizException.notFound("培养方案不存在");
        }
        Map<String, Object> out = new LinkedHashMap<>(serializePlan(plan));
        List<Map<String, Object>> items = new ArrayList<>();
        for (CurriculumPlanItem item : itemMapper.selectList(new LambdaQueryWrapper<CurriculumPlanItem>()
                .eq(CurriculumPlanItem::getPlanId, planId)
                .orderByAsc(CurriculumPlanItem::getSortOrder).orderByAsc(CurriculumPlanItem::getId))) {
            items.add(serializeItem(item));
        }
        out.put("items", items);
        return out;
    }

    public Map<String, Object> createPlan(Map<String, Object> body, int adminId) {
        Integer majorId = toInt(body.get("major_id"));
        Integer enrollYear = toInt(body.get("enroll_year"));
        String name = strOrEmpty(body.get("name"));
        String version = body.containsKey("version") && body.get("version") != null
                ? String.valueOf(body.get("version")) : "v1";
        if (majorId == null || majorMapper.selectById(majorId) == null) {
            throw BizException.badRequest("专业不存在");
        }
        if (enrollYear == null || enrollYear < 2000 || enrollYear > 2100) {
            throw BizException.unprocessable("enroll_year 需在 2000-2100 之间");
        }
        if (name.isEmpty() || name.length() > 100) {
            throw BizException.unprocessable("name 长度需在 1-100 之间");
        }
        if (version.length() > 20) {
            throw BizException.unprocessable("version 最多 20 个字符");
        }
        Long exists = planMapper.selectCount(new LambdaQueryWrapper<CurriculumPlan>()
                .eq(CurriculumPlan::getMajorId, majorId).eq(CurriculumPlan::getEnrollYear, enrollYear)
                .eq(CurriculumPlan::getVersion, version));
        if (exists != null && exists > 0) {
            throw BizException.badRequest("同专业同年级同版本方案已存在");
        }
        CurriculumPlan plan = new CurriculumPlan();
        plan.setMajorId(majorId);
        plan.setEnrollYear(enrollYear);
        plan.setName(name);
        plan.setVersion(version);
        plan.setTotalCredits(numFloat(body.get("total_credits"), 0f));
        plan.setRequiredCredits(numFloat(body.get("required_credits"), null));
        plan.setElectiveCredits(numFloat(body.get("elective_credits"), null));
        plan.setPracticeCredits(numFloat(body.get("practice_credits"), null));
        plan.setCreatedBy(adminId);
        plan.setStatus("draft");
        planMapper.insert(plan);
        return serializePlan(planMapper.selectById(plan.getId()));
    }

    public Map<String, Object> updatePlan(int planId, Map<String, Object> body) {
        CurriculumPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw BizException.notFound("培养方案不存在");
        }
        if (body.containsKey("major_id")) {
            Integer majorId = toInt(body.get("major_id"));
            if (majorId == null || majorMapper.selectById(majorId) == null) {
                throw BizException.badRequest("专业不存在");
            }
            plan.setMajorId(majorId);
        }
        if (body.containsKey("enroll_year") && toInt(body.get("enroll_year")) != null) {
            plan.setEnrollYear(toInt(body.get("enroll_year")));
        }
        if (body.containsKey("name") && body.get("name") != null) {
            plan.setName(String.valueOf(body.get("name")));
        }
        if (body.containsKey("version") && body.get("version") != null) {
            plan.setVersion(String.valueOf(body.get("version")));
        }
        if (body.containsKey("total_credits")) {
            plan.setTotalCredits(numFloat(body.get("total_credits"), 0f));
        }
        if (body.containsKey("required_credits")) {
            plan.setRequiredCredits(numFloat(body.get("required_credits"), null));
        }
        if (body.containsKey("elective_credits")) {
            plan.setElectiveCredits(numFloat(body.get("elective_credits"), null));
        }
        if (body.containsKey("practice_credits")) {
            plan.setPracticeCredits(numFloat(body.get("practice_credits"), null));
        }
        planMapper.updateById(plan);
        return serializePlan(planMapper.selectById(planId));
    }

    public Map<String, Object> deletePlan(int planId) {
        CurriculumPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw BizException.notFound("培养方案不存在");
        }
        if ("published".equals(plan.getStatus())) {
            throw BizException.badRequest("已发布方案请先归档，不能直接删除");
        }
        itemMapper.delete(new LambdaQueryWrapper<CurriculumPlanItem>().eq(CurriculumPlanItem::getPlanId, planId));
        planMapper.deleteById(planId);
        return Map.of("ok", true);
    }

    public Map<String, Object> publishPlan(int planId) {
        CurriculumPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw BizException.notFound("培养方案不存在");
        }
        Long itemCount = itemMapper.selectCount(new LambdaQueryWrapper<CurriculumPlanItem>()
                .eq(CurriculumPlanItem::getPlanId, planId));
        if (itemCount == null || itemCount == 0) {
            throw BizException.badRequest("方案没有课程条目，不能发布");
        }
        plan.setStatus("published");
        plan.setPublishedAt(LocalDateTime.now());
        planMapper.updateById(plan);
        return serializePlan(planMapper.selectById(planId));
    }

    // ==================== 课程条目 ====================

    public Map<String, Object> createItem(int planId, Map<String, Object> body) {
        CurriculumPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw BizException.notFound("培养方案不存在");
        }
        String name = strOrEmpty(body.get("course_name")).trim();
        if (name.isEmpty() || name.length() > 100) {
            throw BizException.unprocessable("course_name 长度需在 1-100 之间");
        }
        String type = validateItemType(strOrEmpty(body.get("course_type")).isEmpty() ? "required" : strOrEmpty(body.get("course_type")));
        Long exists = itemMapper.selectCount(new LambdaQueryWrapper<CurriculumPlanItem>()
                .eq(CurriculumPlanItem::getPlanId, planId).eq(CurriculumPlanItem::getCourseName, name));
        if (exists != null && exists > 0) {
            throw BizException.badRequest("该课程条目已存在");
        }
        CurriculumPlanItem item = new CurriculumPlanItem();
        item.setPlanId(planId);
        item.setCourseCode(emptyToNull(body.get("course_code")));
        item.setCourseName(name);
        item.setCourseType(type);
        item.setRequirementGroup(emptyToNull(body.get("requirement_group")));
        item.setCredit(numFloat(body.get("credit"), 0f));
        item.setSuggestedTerm(toInt(body.get("suggested_term")));
        item.setIsPractice(Boolean.TRUE.equals(body.get("is_practice")));
        item.setNote(emptyToNull(body.get("note")));
        item.setSortOrder(toInt(body.get("sort_order")) == null ? 0 : toInt(body.get("sort_order")));
        itemMapper.insert(item);
        return serializeItem(itemMapper.selectById(item.getId()));
    }

    public Map<String, Object> updateItem(int itemId, Map<String, Object> body) {
        CurriculumPlanItem item = itemMapper.selectById(itemId);
        if (item == null) {
            throw BizException.notFound("课程条目不存在");
        }
        if (body.containsKey("course_code")) {
            item.setCourseCode(emptyToNull(body.get("course_code")));
        }
        if (body.containsKey("course_name") && body.get("course_name") != null) {
            item.setCourseName(String.valueOf(body.get("course_name")));
        }
        if (body.containsKey("course_type")) {
            item.setCourseType(validateItemType(strOrEmpty(body.get("course_type")).isEmpty() ? "required" : strOrEmpty(body.get("course_type"))));
        }
        if (body.containsKey("requirement_group")) {
            item.setRequirementGroup(emptyToNull(body.get("requirement_group")));
        }
        if (body.containsKey("credit")) {
            item.setCredit(numFloat(body.get("credit"), 0f));
        }
        if (body.containsKey("suggested_term")) {
            item.setSuggestedTerm(toInt(body.get("suggested_term")));
        }
        if (body.containsKey("is_practice")) {
            item.setIsPractice(Boolean.TRUE.equals(body.get("is_practice")));
        }
        if (body.containsKey("note")) {
            item.setNote(emptyToNull(body.get("note")));
        }
        if (body.containsKey("sort_order") && toInt(body.get("sort_order")) != null) {
            item.setSortOrder(toInt(body.get("sort_order")));
        }
        itemMapper.updateById(item);
        return serializeItem(itemMapper.selectById(itemId));
    }

    public Map<String, Object> deleteItem(int itemId) {
        CurriculumPlanItem item = itemMapper.selectById(itemId);
        if (item == null) {
            throw BizException.notFound("课程条目不存在");
        }
        itemMapper.deleteById(itemId);
        return Map.of("ok", true);
    }

    // ==================== Excel/CSV 导入条目 ====================

    public Map<String, Object> importItems(int planId, MultipartFile file) {
        CurriculumPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw BizException.notFound("培养方案不存在");
        }
        List<String> errors = new ArrayList<>();
        List<Map<String, Object>> errorRows = new ArrayList<>();
        int total = 0;
        int created = 0;
        int updated = 0;
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        SheetData data;
        try {
            data = readRows(file.getBytes(), filename);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.badRequest("解析文件失败：" + e.getMessage());
        }
        List<String> headers = data.headers;
        int idxName = findCol(headers, "课程名称", "课程", "course_name", "name");
        int idxType = findCol(headers, "课程类型", "类型", "course_type", "type");
        int idxCredit = findCol(headers, "学分", "credit");
        int idxTerm = findCol(headers, "建议学期", "学期", "suggested_term", "term");
        int idxCode = findCol(headers, "课程代码", "代码", "course_code", "code");
        int idxGroup = findCol(headers, "要求组", "模块", "requirement_group", "group");
        int idxPractice = findCol(headers, "实践", "是否实践", "is_practice", "practice");
        if (idxName < 0) {
            throw BizException.badRequest("Excel 缺少必要列：课程名称");
        }
        int rowIdx = 2;
        for (List<Object> row : data.rows) {
            String name = norm(cell(row, idxName));
            if (name.isEmpty()) {
                errorRows.add(rowError(rowIdx, "课程名称为空"));
                rowIdx++;
                continue;
            }
            String typeRaw = idxType >= 0 ? norm(cell(row, idxType)) : "required";
            String courseType = TYPE_MAP.getOrDefault(typeRaw, typeRaw.isEmpty() ? "required" : typeRaw);
            if (!VALID_TYPES.contains(courseType)) {
                errorRows.add(rowError(rowIdx, "课程类型「" + typeRaw + "」不合法"));
                rowIdx++;
                continue;
            }
            Double credit = idxCredit >= 0 ? toFloat(cell(row, idxCredit)) : 0.0;
            if (credit == null || credit < 0) {
                errorRows.add(rowError(rowIdx, "学分不是有效数字"));
                rowIdx++;
                continue;
            }
            Integer term = null;
            if (idxTerm >= 0) {
                String termRaw = norm(cell(row, idxTerm));
                if (!termRaw.isEmpty()) {
                    try {
                        term = (int) Double.parseDouble(termRaw);
                    } catch (Exception ignored) {
                    }
                }
            }
            String code = idxCode >= 0 ? norm(cell(row, idxCode)) : "";
            String group = idxGroup >= 0 ? norm(cell(row, idxGroup)) : "";
            String practiceRaw = idxPractice >= 0 ? norm(cell(row, idxPractice)) : "";
            String pr = practiceRaw.toLowerCase();
            boolean isPractice = Set.of("1", "true", "是", "y", "yes").contains(pr) || "practice".equals(courseType);

            total++;
            CurriculumPlanItem existing = itemMapper.selectOne(new LambdaQueryWrapper<CurriculumPlanItem>()
                    .eq(CurriculumPlanItem::getPlanId, planId).eq(CurriculumPlanItem::getCourseName, name).last("LIMIT 1"));
            if (existing != null) {
                if (!code.isEmpty()) {
                    existing.setCourseCode(code);
                }
                existing.setCourseType(courseType);
                if (!group.isEmpty()) {
                    existing.setRequirementGroup(group);
                }
                existing.setCredit(credit.floatValue());
                existing.setSuggestedTerm(term);
                existing.setIsPractice(isPractice);
                itemMapper.updateById(existing);
                updated++;
            } else {
                CurriculumPlanItem item = new CurriculumPlanItem();
                item.setPlanId(planId);
                item.setCourseCode(code.isEmpty() ? null : code);
                item.setCourseName(name);
                item.setCourseType(courseType);
                item.setRequirementGroup(group.isEmpty() ? null : group);
                item.setCredit(credit.floatValue());
                item.setSuggestedTerm(term);
                item.setIsPractice(isPractice);
                item.setSortOrder(0);
                itemMapper.insert(item);
                created++;
            }
            rowIdx++;
        }
        if (plan.getTotalCredits() == null || plan.getTotalCredits() == 0f) {
            float sum = 0;
            for (CurriculumPlanItem it : itemMapper.selectList(new LambdaQueryWrapper<CurriculumPlanItem>()
                    .eq(CurriculumPlanItem::getPlanId, planId))) {
                sum += it.getCredit() == null ? 0 : it.getCredit();
            }
            plan.setTotalCredits((float) CreditAuditService.round2(sum));
            planMapper.updateById(plan);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", total);
        out.put("created", created);
        out.put("updated", updated);
        out.put("skipped", 0);
        out.put("errors", errorRows);
        return out;
    }

    // ==================== 审计 ====================

    public Map<String, Object> audit(Integer studentId, Integer planId, Integer majorId, Integer enrollYear) {
        if (studentId != null) {
            User student = userMapper.selectById(studentId);
            if (student == null) {
                throw BizException.notFound("学生不存在");
            }
            return creditAudit.buildAudit(student);
        }
        CurriculumPlan plan = null;
        if (planId != null && planId != 0) {
            plan = planMapper.selectById(planId);
        } else if (majorId != null && majorId != 0) {
            LambdaQueryWrapper<CurriculumPlan> q = new LambdaQueryWrapper<CurriculumPlan>()
                    .eq(CurriculumPlan::getMajorId, majorId).eq(CurriculumPlan::getStatus, "published");
            if (enrollYear != null && enrollYear != 0) {
                q.eq(CurriculumPlan::getEnrollYear, enrollYear);
            }
            q.orderByDesc(CurriculumPlan::getPublishedAt).orderByDesc(CurriculumPlan::getId).last("LIMIT 1");
            plan = planMapper.selectOne(q);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (plan == null) {
            out.put("plan", null);
            out.put("students", List.of());
            return out;
        }
        out.put("plan", serializePlan(plan));
        out.put("students", creditAudit.auditStudents(plan));
        return out;
    }

    // ==================== 序列化 / 工具 ====================

    public Map<String, Object> serializeItem(CurriculumPlanItem item) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", item.getId());
        m.put("plan_id", item.getPlanId());
        m.put("course_code", item.getCourseCode());
        m.put("course_name", item.getCourseName());
        m.put("course_type", item.getCourseType());
        m.put("course_type_label", CreditAuditService.COURSE_TYPE_LABELS.getOrDefault(item.getCourseType(), item.getCourseType()));
        m.put("requirement_group", item.getRequirementGroup());
        m.put("credit", item.getCredit());
        m.put("suggested_term", item.getSuggestedTerm());
        m.put("is_practice", item.getIsPractice());
        m.put("note", item.getNote());
        m.put("sort_order", item.getSortOrder());
        return m;
    }

    public Map<String, Object> serializePlan(CurriculumPlan plan) {
        Long count = itemMapper.selectCount(new LambdaQueryWrapper<CurriculumPlanItem>()
                .eq(CurriculumPlanItem::getPlanId, plan.getId()));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", plan.getId());
        m.put("major_id", plan.getMajorId());
        m.put("enroll_year", plan.getEnrollYear());
        m.put("name", plan.getName());
        m.put("version", plan.getVersion());
        m.put("total_credits", plan.getTotalCredits());
        m.put("required_credits", plan.getRequiredCredits());
        m.put("elective_credits", plan.getElectiveCredits());
        m.put("practice_credits", plan.getPracticeCredits());
        m.put("status", plan.getStatus());
        m.put("published_at", plan.getPublishedAt() == null ? null : plan.getPublishedAt().toString());
        m.put("created_at", plan.getCreatedAt() == null ? "" : plan.getCreatedAt().toString());
        m.put("updated_at", plan.getUpdatedAt() == null ? "" : plan.getUpdatedAt().toString());
        m.put("item_count", count == null ? 0 : count.intValue());
        return m;
    }

    private static String validateItemType(String value) {
        String v = value == null || value.trim().isEmpty() ? "required" : value.trim();
        if (!VALID_TYPES.contains(v)) {
            throw BizException.badRequest("课程类型仅支持 required/elective/practice/general");
        }
        return v;
    }

    private static String strOrEmpty(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String emptyToNull(Object o) {
        if (o == null) {
            return null;
        }
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }

    private static Float numFloat(Object o, Float dft) {
        if (o == null) {
            return dft;
        }
        if (o instanceof Number n) {
            return n.floatValue();
        }
        try {
            return Float.parseFloat(String.valueOf(o).trim());
        } catch (Exception e) {
            return dft;
        }
    }

    private static Integer toInt(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return (int) Double.parseDouble(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static Map<String, Object> rowError(int row, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", row);
        m.put("msg", msg);
        return m;
    }

    // ---- 极简表格读取（xlsx/xls/csv），与 admin/grades 的读取口径一致 ----

    private record SheetData(List<String> headers, List<List<Object>> rows) {
    }

    private SheetData readRows(byte[] contents, String filename) {
        String name = filename == null ? "" : filename.toLowerCase();
        if (name.endsWith(".csv")) {
            String text = new String(contents, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            List<List<String>> parsed = parseCsv(text);
            if (parsed.isEmpty()) {
                return new SheetData(List.of(), List.of());
            }
            List<String> headers = new ArrayList<>();
            for (String c : parsed.get(0)) {
                headers.add(c == null ? "" : c.trim());
            }
            List<List<Object>> rows = new ArrayList<>();
            for (int i = 1; i < parsed.size(); i++) {
                rows.add(new ArrayList<>(parsed.get(i)));
            }
            return new SheetData(headers, rows);
        }
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(contents))) {
            Sheet ws = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            int last = ws.getLastRowNum();
            if (last < 0) {
                return new SheetData(List.of(), List.of());
            }
            List<String> headers = new ArrayList<>();
            Row hr = ws.getRow(0);
            if (hr != null) {
                for (int i = 0; i < hr.getLastCellNum(); i++) {
                    Cell c = hr.getCell(i);
                    headers.add(c == null ? "" : fmt.formatCellValue(c).trim());
                }
            }
            List<List<Object>> rows = new ArrayList<>();
            for (int r = 1; r <= last; r++) {
                Row row = ws.getRow(r);
                List<Object> vals = new ArrayList<>();
                if (row != null) {
                    for (int i = 0; i < Math.max(headers.size(), row.getLastCellNum()); i++) {
                        Cell c = row.getCell(i);
                        if (c == null) {
                            vals.add(null);
                        } else if (c.getCellType() == CellType.NUMERIC) {
                            vals.add(c.getNumericCellValue());
                        } else {
                            vals.add(fmt.formatCellValue(c));
                        }
                    }
                }
                rows.add(vals);
            }
            return new SheetData(headers, rows);
        } catch (Exception e) {
            throw BizException.badRequest("解析文件失败：" + e.getMessage());
        }
    }

    private static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> cur = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                cur.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                cur.add(field.toString());
                field.setLength(0);
                rows.add(cur);
                cur = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (!field.isEmpty() || !cur.isEmpty()) {
            cur.add(field.toString());
            rows.add(cur);
        }
        return rows;
    }

    private static String norm(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static Object cell(List<Object> row, int idx) {
        return (idx >= 0 && idx < row.size()) ? row.get(idx) : null;
    }

    private static Double toFloat(Object v) {
        if (v == null || "".equals(v)) {
            return null;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static int findCol(List<String> headers, String... keys) {
        List<String> normalized = new ArrayList<>();
        for (String h : headers) {
            normalized.add(h == null ? "" : h.toLowerCase().replace(" ", "").replace("_", ""));
        }
        for (String key : keys) {
            String target = key.toLowerCase().replace(" ", "").replace("_", "");
            int idx = normalized.indexOf(target);
            if (idx >= 0) {
                return idx;
            }
        }
        return -1;
    }
}
