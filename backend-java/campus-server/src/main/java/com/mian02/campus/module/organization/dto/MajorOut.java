package com.mian02.campus.module.organization.dto;

import lombok.Data;

@Data
public class MajorOut {

    private Integer id;
    private Integer collegeId;
    private String name;
    private String code;
    private String description;
    private String collegeName;
}
