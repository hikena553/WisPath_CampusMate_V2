package com.mian02.campus.module.auth.dto;

import lombok.Data;
import lombok.EqualsAndHashCode;

/** /api/auth/me：UserInfo + password_needs_change（与 Python current_identity 一致） */
@Data
@EqualsAndHashCode(callSuper = true)
public class MeResponse extends UserInfo {

    private Boolean passwordNeedsChange;
}
