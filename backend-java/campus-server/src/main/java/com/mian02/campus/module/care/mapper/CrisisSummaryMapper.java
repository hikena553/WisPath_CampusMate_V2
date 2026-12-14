package com.mian02.campus.module.care.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** 危机预警聚合查询（每个学生只看最新一条 summary） */
@Mapper
public interface CrisisSummaryMapper {

    @Select("""
            SELECT level, COUNT(*) AS cnt FROM (
                SELECT student_id, level,
                       ROW_NUMBER() OVER (PARTITION BY student_id ORDER BY created_at DESC) AS rn
                FROM ai_dialog_summaries
            ) t WHERE rn = 1 GROUP BY level
            """)
    List<Map<String, Object>> countLatestByLevel();
}
