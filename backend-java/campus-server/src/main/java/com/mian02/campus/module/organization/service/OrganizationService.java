package com.mian02.campus.module.organization.service;

import com.mian02.campus.module.organization.dto.ClassGroupCreate;
import com.mian02.campus.module.organization.dto.ClassGroupOut;
import com.mian02.campus.module.organization.dto.CollegeCreate;
import com.mian02.campus.module.organization.dto.CollegeOut;
import com.mian02.campus.module.organization.dto.MajorCreate;
import com.mian02.campus.module.organization.dto.MajorOut;
import com.mian02.campus.module.organization.dto.OrgScopeOut;

import java.util.List;
import java.util.Map;

public interface OrganizationService {

    OrgScopeOut orgScope(long userId);

    List<CollegeOut> listColleges();

    CollegeOut createCollege(CollegeCreate req);

    CollegeOut updateCollege(int collegeId, CollegeCreate req);

    Map<String, Object> deleteCollege(int collegeId);

    List<MajorOut> listMajors(Integer collegeId);

    MajorOut createMajor(MajorCreate req);

    MajorOut updateMajor(int majorId, MajorCreate req);

    Map<String, Object> deleteMajor(int majorId);

    List<ClassGroupOut> listClassGroups(Integer majorId, Integer collegeId);

    ClassGroupOut createClassGroup(ClassGroupCreate req);

    ClassGroupOut updateClassGroup(int cgId, ClassGroupCreate req);

    Map<String, Object> deleteClassGroup(int cgId);
}
