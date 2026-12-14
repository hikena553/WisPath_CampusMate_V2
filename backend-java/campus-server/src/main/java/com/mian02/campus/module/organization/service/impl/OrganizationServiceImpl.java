package com.mian02.campus.module.organization.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.module.academic.entity.ClassGroup;
import com.mian02.campus.module.academic.entity.College;
import com.mian02.campus.module.academic.entity.Major;
import com.mian02.campus.module.academic.mapper.ClassGroupMapper;
import com.mian02.campus.module.academic.mapper.CollegeMapper;
import com.mian02.campus.module.academic.mapper.MajorMapper;
import com.mian02.campus.module.organization.dto.ClassGroupCreate;
import com.mian02.campus.module.organization.dto.ClassGroupOut;
import com.mian02.campus.module.organization.dto.CollegeCreate;
import com.mian02.campus.module.organization.dto.CollegeOut;
import com.mian02.campus.module.organization.dto.MajorCreate;
import com.mian02.campus.module.organization.dto.MajorOut;
import com.mian02.campus.module.organization.dto.OrgScopeOut;
import com.mian02.campus.module.organization.service.OrganizationService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 组织架构（学院/专业/班级）管理：1:1 复刻 Python app/api/organization.py。
 * 修改名称时同步刷新 users 冗余字段（college / department / class_name），保证学生端展示一致。
 */
@Service
@RequiredArgsConstructor
public class OrganizationServiceImpl implements OrganizationService {

    private final CollegeMapper collegeMapper;
    private final MajorMapper majorMapper;
    private final ClassGroupMapper classGroupMapper;
    private final UserMapper userMapper;

    // ==================== 组织范围 ====================

    @Override
    public OrgScopeOut orgScope(long userId) {
        User user = userMapper.selectById(userId);
        OrgScopeOut out = new OrgScopeOut();
        if (user == null) {
            return out;
        }
        ClassGroup cg = user.getClassGroupId() == null ? null : classGroupMapper.selectById(user.getClassGroupId());
        Major major = cg == null ? null : majorMapper.selectById(cg.getMajorId());
        College college = major == null ? null : collegeMapper.selectById(major.getCollegeId());
        if (college == null && user.getCollege() != null && !user.getCollege().isBlank()) {
            college = collegeMapper.selectOne(new LambdaQueryWrapper<College>().eq(College::getName, user.getCollege()));
        }
        String scope;
        if (cg != null && major != null && college != null) {
            scope = "class";
        } else if (major != null && college != null) {
            scope = "major";
        } else if (college != null) {
            scope = "college";
        } else {
            scope = "all";
        }
        out.setScope(scope);
        if (college != null) {
            out.setCollegeId(college.getId());
            out.setCollegeName(college.getName());
        }
        if (major != null) {
            out.setMajorId(major.getId());
            out.setMajorName(major.getName());
        }
        if (cg != null) {
            out.setClassGroupId(cg.getId());
            out.setClassGroupName(cg.getName());
        }
        return out;
    }

    // ==================== 学院 ====================

    @Override
    public List<CollegeOut> listColleges() {
        return collegeMapper.selectList(new LambdaQueryWrapper<College>().orderByAsc(College::getId))
                .stream().map(this::toCollegeOut).toList();
    }

    @Override
    public CollegeOut createCollege(CollegeCreate req) {
        if (collegeMapper.selectCount(new LambdaQueryWrapper<College>().eq(College::getName, req.getName())) > 0) {
            throw BizException.badRequest("学院名称已存在");
        }
        if (collegeMapper.selectCount(new LambdaQueryWrapper<College>().eq(College::getCode, req.getCode())) > 0) {
            throw BizException.badRequest("学院代码已存在");
        }
        College obj = new College();
        obj.setName(req.getName());
        obj.setCode(req.getCode());
        obj.setDescription(req.getDescription());
        collegeMapper.insert(obj);
        return toCollegeOut(collegeMapper.selectById(obj.getId()));
    }

    @Override
    @Transactional
    public CollegeOut updateCollege(int collegeId, CollegeCreate req) {
        College obj = collegeMapper.selectById(collegeId);
        if (obj == null) {
            throw BizException.notFound("学院不存在");
        }
        String oldName = obj.getName();
        if (req.getName() != null) {
            obj.setName(req.getName());
        }
        if (req.getCode() != null) {
            obj.setCode(req.getCode());
        }
        if (req.getDescription() != null) {
            obj.setDescription(req.getDescription());
        }
        collegeMapper.updateById(obj);
        if (!Objects.equals(oldName, obj.getName())) {
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getCollege, oldName)
                    .set(User::getCollege, obj.getName()));
        }
        return toCollegeOut(collegeMapper.selectById(collegeId));
    }

    @Override
    public Map<String, Object> deleteCollege(int collegeId) {
        College obj = collegeMapper.selectById(collegeId);
        if (obj == null) {
            throw BizException.notFound("学院不存在");
        }
        Long used = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getCollege, obj.getName()));
        if (used != null && used > 0) {
            throw BizException.badRequest("该学院下仍有 " + used + " 名用户，无法删除。请先移除或调整相关用户所属学院");
        }
        collegeMapper.deleteById(collegeId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    // ==================== 专业 ====================

    @Override
    public List<MajorOut> listMajors(Integer collegeId) {
        LambdaQueryWrapper<Major> q = new LambdaQueryWrapper<>();
        if (collegeId != null && collegeId != 0) {
            q.eq(Major::getCollegeId, collegeId);
        }
        q.orderByAsc(Major::getId);
        List<Major> rows = majorMapper.selectList(q);
        Map<Integer, String> collegeNames = new HashMap<>();
        for (College c : collegeMapper.selectList(null)) {
            collegeNames.put(c.getId(), c.getName());
        }
        List<MajorOut> result = new ArrayList<>();
        for (Major m : rows) {
            result.add(toMajorOut(m, collegeNames.get(m.getCollegeId())));
        }
        return result;
    }

    @Override
    public MajorOut createMajor(MajorCreate req) {
        if (req.getCollegeId() == null || collegeMapper.selectById(req.getCollegeId()) == null) {
            throw BizException.badRequest("所属学院不存在");
        }
        Major obj = new Major();
        obj.setCollegeId(req.getCollegeId());
        obj.setName(req.getName());
        obj.setCode(req.getCode());
        obj.setDescription(req.getDescription());
        majorMapper.insert(obj);
        return toMajorOut(majorMapper.selectById(obj.getId()), collegeNameOf(obj.getCollegeId()));
    }

    @Override
    @Transactional
    public MajorOut updateMajor(int majorId, MajorCreate req) {
        Major obj = majorMapper.selectById(majorId);
        if (obj == null) {
            throw BizException.notFound("专业不存在");
        }
        String oldName = obj.getName();
        Integer oldCollegeId = obj.getCollegeId();
        if (req.getCollegeId() != null) {
            obj.setCollegeId(req.getCollegeId());
        }
        if (req.getName() != null) {
            obj.setName(req.getName());
        }
        if (req.getCode() != null) {
            obj.setCode(req.getCode());
        }
        if (req.getDescription() != null) {
            obj.setDescription(req.getDescription());
        }
        majorMapper.updateById(obj);
        if (req.getName() != null && !req.getName().equals(oldName)) {
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getMajorId, majorId)
                    .set(User::getDepartment, req.getName()));
        }
        if (req.getCollegeId() != null && !req.getCollegeId().equals(oldCollegeId)) {
            College college = collegeMapper.selectById(req.getCollegeId());
            if (college != null) {
                userMapper.update(null, new LambdaUpdateWrapper<User>()
                        .eq(User::getMajorId, majorId)
                        .set(User::getCollege, college.getName()));
            }
        }
        return toMajorOut(majorMapper.selectById(majorId), collegeNameOf(obj.getCollegeId()));
    }

    @Override
    public Map<String, Object> deleteMajor(int majorId) {
        Major obj = majorMapper.selectById(majorId);
        if (obj == null) {
            throw BizException.notFound("专业不存在");
        }
        Long cgCount = classGroupMapper.selectCount(new LambdaQueryWrapper<ClassGroup>().eq(ClassGroup::getMajorId, majorId));
        if (cgCount != null && cgCount > 0) {
            throw BizException.badRequest("该专业下仍有 " + cgCount + " 个班级，无法删除。请先删除或调整班级");
        }
        majorMapper.deleteById(majorId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    // ==================== 班级 ====================

    @Override
    public List<ClassGroupOut> listClassGroups(Integer majorId, Integer collegeId) {
        LambdaQueryWrapper<ClassGroup> q = new LambdaQueryWrapper<>();
        if (majorId != null && majorId != 0) {
            q.eq(ClassGroup::getMajorId, majorId);
        } else if (collegeId != null && collegeId != 0) {
            List<Integer> majorIds = majorMapper.selectList(new LambdaQueryWrapper<Major>().eq(Major::getCollegeId, collegeId))
                    .stream().map(Major::getId).toList();
            if (majorIds.isEmpty()) {
                return Collections.emptyList();
            }
            q.in(ClassGroup::getMajorId, majorIds);
        }
        q.orderByDesc(ClassGroup::getGrade).orderByAsc(ClassGroup::getId);
        List<ClassGroup> rows = classGroupMapper.selectList(q);
        List<Integer> cgIds = rows.stream().map(ClassGroup::getId).toList();

        Map<Integer, Integer> realCounts = new HashMap<>();
        if (!cgIds.isEmpty()) {
            QueryWrapper<User> cw = new QueryWrapper<>();
            cw.select("class_group_id AS cid", "COUNT(id) AS cnt")
                    .eq("role", "STUDENT")
                    .in("class_group_id", cgIds)
                    .groupBy("class_group_id");
            for (Map<String, Object> row : userMapper.selectMaps(cw)) {
                Object cid = row.get("cid") != null ? row.get("cid") : row.get("class_group_id");
                Object cnt = row.get("cnt");
                if (cid != null && cnt != null) {
                    realCounts.put(((Number) cid).intValue(), ((Number) cnt).intValue());
                }
            }
        }

        Map<Integer, Major> majorMap = new HashMap<>();
        for (Major m : majorMapper.selectList(null)) {
            majorMap.put(m.getId(), m);
        }
        Map<Integer, String> collegeNames = new HashMap<>();
        for (College c : collegeMapper.selectList(null)) {
            collegeNames.put(c.getId(), c.getName());
        }

        List<ClassGroupOut> result = new ArrayList<>();
        for (ClassGroup cg : rows) {
            Major m = majorMap.get(cg.getMajorId());
            result.add(toClassGroupOut(cg, m == null ? null : m.getName(),
                    m == null ? null : collegeNames.get(m.getCollegeId()),
                    realCounts.getOrDefault(cg.getId(), 0)));
        }
        return result;
    }

    @Override
    public ClassGroupOut createClassGroup(ClassGroupCreate req) {
        if (req.getMajorId() == null || majorMapper.selectById(req.getMajorId()) == null) {
            throw BizException.badRequest("所属专业不存在");
        }
        ClassGroup obj = new ClassGroup();
        obj.setMajorId(req.getMajorId());
        obj.setName(req.getName());
        obj.setGrade(req.getGrade());
        obj.setStudentCount(0);
        classGroupMapper.insert(obj);
        return reloadClassGroupOut(obj.getId());
    }

    @Override
    @Transactional
    public ClassGroupOut updateClassGroup(int cgId, ClassGroupCreate req) {
        ClassGroup obj = classGroupMapper.selectById(cgId);
        if (obj == null) {
            throw BizException.notFound("班级不存在");
        }
        String oldName = obj.getName();
        if (req.getMajorId() != null) {
            obj.setMajorId(req.getMajorId());
        }
        if (req.getName() != null) {
            obj.setName(req.getName());
        }
        if (req.getGrade() != null) {
            obj.setGrade(req.getGrade());
        }
        classGroupMapper.updateById(obj);
        if (!Objects.equals(oldName, obj.getName())) {
            userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getClassGroupId, cgId)
                    .set(User::getClassName, obj.getName()));
        }
        return reloadClassGroupOut(cgId);
    }

    @Override
    @Transactional
    public Map<String, Object> deleteClassGroup(int cgId) {
        ClassGroup obj = classGroupMapper.selectById(cgId);
        if (obj == null) {
            throw BizException.notFound("班级不存在");
        }
        userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getClassGroupId, cgId)
                .set(User::getClassGroupId, null)
                .set(User::getClassName, null));
        classGroupMapper.deleteById(cgId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("message", "班级已删除，关联学生已同步解除");
        return out;
    }

    // ==================== 映射 ====================

    private ClassGroupOut reloadClassGroupOut(int cgId) {
        ClassGroup cg = classGroupMapper.selectById(cgId);
        Major major = cg.getMajorId() == null ? null : majorMapper.selectById(cg.getMajorId());
        College college = major == null ? null : collegeMapper.selectById(major.getCollegeId());
        return toClassGroupOut(cg, major == null ? null : major.getName(),
                college == null ? null : college.getName(), null);
    }

    private String collegeNameOf(Integer collegeId) {
        if (collegeId == null) {
            return null;
        }
        College c = collegeMapper.selectById(collegeId);
        return c == null ? null : c.getName();
    }

    private CollegeOut toCollegeOut(College c) {
        CollegeOut out = new CollegeOut();
        out.setId(c.getId());
        out.setName(c.getName());
        out.setCode(c.getCode());
        out.setDescription(c.getDescription());
        return out;
    }

    private MajorOut toMajorOut(Major m, String collegeName) {
        MajorOut out = new MajorOut();
        out.setId(m.getId());
        out.setCollegeId(m.getCollegeId());
        out.setName(m.getName());
        out.setCode(m.getCode());
        out.setDescription(m.getDescription());
        out.setCollegeName(collegeName);
        return out;
    }

    private ClassGroupOut toClassGroupOut(ClassGroup cg, String majorName, String collegeName, Integer studentCount) {
        ClassGroupOut out = new ClassGroupOut();
        out.setId(cg.getId());
        out.setMajorId(cg.getMajorId());
        out.setName(cg.getName());
        out.setGrade(cg.getGrade());
        out.setStudentCount(studentCount == null ? cg.getStudentCount() : studentCount);
        out.setMajorName(majorName);
        out.setCollegeName(collegeName);
        return out;
    }
}
