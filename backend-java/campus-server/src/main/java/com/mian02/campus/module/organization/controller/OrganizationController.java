package com.mian02.campus.module.organization.controller;

import com.mian02.campus.infra.security.AuthenticatedUser;
import com.mian02.campus.module.organization.dto.ClassGroupCreate;
import com.mian02.campus.module.organization.dto.ClassGroupOut;
import com.mian02.campus.module.organization.dto.CollegeCreate;
import com.mian02.campus.module.organization.dto.CollegeOut;
import com.mian02.campus.module.organization.dto.MajorCreate;
import com.mian02.campus.module.organization.dto.MajorOut;
import com.mian02.campus.module.organization.dto.OrgScopeOut;
import com.mian02.campus.module.organization.service.OrganizationService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 组织架构管理（/api/admin/colleges|majors|class-groups|org-scope） */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class OrganizationController {

    private final OrganizationService organizationService;

    @GetMapping("/org-scope")
    public OrgScopeOut orgScope(Authentication authentication) {
        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        return organizationService.orgScope(user.id());
    }

    // ==================== 学院 ====================

    @GetMapping("/colleges")
    public List<CollegeOut> listColleges() {
        return organizationService.listColleges();
    }

    @PostMapping("/colleges")
    public CollegeOut createCollege(@RequestBody CollegeCreate req) {
        return organizationService.createCollege(req);
    }

    @PutMapping("/colleges/{college_id}")
    public CollegeOut updateCollege(@PathVariable("college_id") int collegeId, @RequestBody CollegeCreate req) {
        return organizationService.updateCollege(collegeId, req);
    }

    @DeleteMapping("/colleges/{college_id}")
    public Map<String, Object> deleteCollege(@PathVariable("college_id") int collegeId) {
        return organizationService.deleteCollege(collegeId);
    }

    // ==================== 专业 ====================

    @GetMapping("/majors")
    public List<MajorOut> listMajors(@RequestParam(name = "college_id", required = false) Integer collegeId) {
        return organizationService.listMajors(collegeId);
    }

    @PostMapping("/majors")
    public MajorOut createMajor(@RequestBody MajorCreate req) {
        return organizationService.createMajor(req);
    }

    @PutMapping("/majors/{major_id}")
    public MajorOut updateMajor(@PathVariable("major_id") int majorId, @RequestBody MajorCreate req) {
        return organizationService.updateMajor(majorId, req);
    }

    @DeleteMapping("/majors/{major_id}")
    public Map<String, Object> deleteMajor(@PathVariable("major_id") int majorId) {
        return organizationService.deleteMajor(majorId);
    }

    // ==================== 班级 ====================

    @GetMapping("/class-groups")
    public List<ClassGroupOut> listClassGroups(
            @RequestParam(name = "major_id", required = false) Integer majorId,
            @RequestParam(name = "college_id", required = false) Integer collegeId) {
        return organizationService.listClassGroups(majorId, collegeId);
    }

    @PostMapping("/class-groups")
    public ClassGroupOut createClassGroup(@RequestBody ClassGroupCreate req) {
        return organizationService.createClassGroup(req);
    }

    @PutMapping("/class-groups/{cg_id}")
    public ClassGroupOut updateClassGroup(@PathVariable("cg_id") int cgId, @RequestBody ClassGroupCreate req) {
        return organizationService.updateClassGroup(cgId, req);
    }

    @DeleteMapping("/class-groups/{cg_id}")
    public Map<String, Object> deleteClassGroup(@PathVariable("cg_id") int cgId) {
        return organizationService.deleteClassGroup(cgId);
    }
}
