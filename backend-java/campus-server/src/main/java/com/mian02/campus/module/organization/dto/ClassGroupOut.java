package com.mian02.campus.module.organization.dto;

import lombok.Data;

@Data
public class ClassGroupOut {

    private Integer id;
    private Integer majorId;
    private String name;
    private Integer grade;
    private Integer studentCount;
    private String majorName;
    private String collegeName;
}
