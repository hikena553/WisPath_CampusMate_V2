package com.mian02.campus.module.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class QuickCredentialResponse {

    private String quickToken;
    private List<String> quickChannels;
}
