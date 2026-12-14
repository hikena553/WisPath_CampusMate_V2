package com.mian02.campus.module.portfolio.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 数值工具：复刻 Python round() 的「银行家舍入 + 按二进制真值取整」语义。 */
public final class ResumeNumbers {

    private ResumeNumbers() {
    }

    public static double round(double value, int scale) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return value;
        }
        // new BigDecimal(double) 取的是二进制浮点的精确十进制展开，与 Python round 的判定一致
        return new BigDecimal(value).setScale(scale, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** 与 Python 打印 float 一致：80.0 → "80.0"，85.5 → "85.5"。 */
    public static String pyFloat(double value) {
        return Double.toString(value);
    }
}
