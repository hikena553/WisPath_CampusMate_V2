package com.mian02.campus.module.organization.dto;

import lombok.Data;

/**
 * 当前用户「所在组织」的范围（通讯录收敛用）。
 * scope: all（未归属任何组织，展示全部）/ college / major / class
 */
@Data
public class OrgScopeOut {

    private String scope = "all";
    private Integer collegeId;
    private String collegeName;
    private Integer majorId;
    private String majorName;
    private Integer classGroupId;
    private String classGroupName;
}
