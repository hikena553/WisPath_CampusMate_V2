package com.mian02.campus.infra.vector;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/**
 * PostgreSQL + pgvector 向量仓储（仅存知识库分块向量，与 MySQL 业务库分离）。
 * 默认关闭：campus.pg.enabled=false 时全部方法为 no-op / 返回空，检索走 MySQL embedding_json 余弦（与 Python 一致）。
 * 开启后 Java 写入分块向量时双写，检索优先走 PG 的 HNSW 余弦索引，失败自动回退 MySQL。
 */
@Slf4j
@Component
public class PgVectorStore {

    @Value("${campus.pg.enabled:false}")
    private boolean enabled;
    @Value("${campus.pg.url:jdbc:postgresql://127.0.0.1:5432/smart_campus_vector}")
    private String url;
    @Value("${campus.pg.username:campus}")
    private String username;
    @Value("${campus.pg.password:}")
    private String password;

    public boolean isEnabled() {
        return enabled;
    }

    public record VectorHit(long chunkId, long documentId, double score) {
    }

    private Connection connect() throws Exception {
        Class.forName("org.postgresql.Driver");
        return DriverManager.getConnection(url, username, password);
    }

    private static String literal(double[] vec) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vec.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vec[i]);
        }
        return sb.append(']').toString();
    }

    public void upsert(long chunkId, long documentId, String content, double[] embedding, String model) {
        if (!enabled) {
            return;
        }
        String sql = """
                INSERT INTO vector_chunks (chunk_id, document_id, content, embedding, model, updated_at)
                VALUES (?, ?, ?, ?::vector, ?, now())
                ON CONFLICT (chunk_id) DO UPDATE SET
                  document_id = EXCLUDED.document_id, content = EXCLUDED.content,
                  embedding = EXCLUDED.embedding, model = EXCLUDED.model, updated_at = now()
                """;
        try (Connection conn = connect(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, chunkId);
            ps.setLong(2, documentId);
            ps.setString(3, content);
            ps.setString(4, literal(embedding));
            ps.setString(5, model);
            ps.executeUpdate();
        } catch (Exception e) {
            log.warn("pgvector upsert 失败 chunk_id={}: {}", chunkId, e.getMessage());
        }
    }

    public void deleteByChunk(long chunkId) {
        if (!enabled) {
            return;
        }
        try (Connection conn = connect(); PreparedStatement ps = conn.prepareStatement("DELETE FROM vector_chunks WHERE chunk_id = ?")) {
            ps.setLong(1, chunkId);
            ps.executeUpdate();
        } catch (Exception e) {
            log.warn("pgvector 删除失败 chunk_id={}: {}", chunkId, e.getMessage());
        }
    }

    public void deleteByDocument(long documentId) {
        if (!enabled) {
            return;
        }
        try (Connection conn = connect(); PreparedStatement ps = conn.prepareStatement("DELETE FROM vector_chunks WHERE document_id = ?")) {
            ps.setLong(1, documentId);
            ps.executeUpdate();
        } catch (Exception e) {
            log.warn("pgvector 按文档删除失败 document_id={}: {}", documentId, e.getMessage());
        }
    }

    /** 余弦相似度检索：1 - cosine_distance >= minScore */
    public List<VectorHit> search(double[] queryVec, int limit, double minScore) {
        List<VectorHit> out = new ArrayList<>();
        if (!enabled) {
            return out;
        }
        String sql = """
                SELECT chunk_id, document_id, 1 - (embedding <=> ?::vector) AS score
                FROM vector_chunks
                WHERE 1 - (embedding <=> ?::vector) >= ?
                ORDER BY embedding <=> ?::vector
                LIMIT ?
                """;
        try (Connection conn = connect(); PreparedStatement ps = conn.prepareStatement(sql)) {
            String lit = literal(queryVec);
            ps.setString(1, lit);
            ps.setString(2, lit);
            ps.setDouble(3, minScore);
            ps.setString(4, lit);
            ps.setInt(5, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new VectorHit(rs.getLong(1), rs.getLong(2), rs.getDouble(3)));
                }
            }
        } catch (Exception e) {
            log.warn("pgvector 检索失败，回退 MySQL: {}", e.getMessage());
            return new ArrayList<>();
        }
        return out;
    }
}
