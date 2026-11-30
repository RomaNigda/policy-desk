package org.example.policydesk.policy;

import java.sql.Types;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PolicyRepository {

    private final JdbcClient jdbc;

    PolicyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void saveAll(List<PolicyDocument> documents) {
        for (PolicyDocument document : documents) {
            long versionId = saveVersion(document.version());
            List<PolicyDocument.Section> sections = document.sections();
            for (int index = 0; index < sections.size(); index++) {
                saveSection(versionId, index + 1, sections.get(index));
            }
            jdbc.sql("DELETE FROM policy_chunks WHERE version_id = :versionId AND section_index > :sectionCount")
                    .param("versionId", versionId)
                    .param("sectionCount", sections.size())
                    .update();
        }
    }

    private long saveVersion(PolicyDocument.Version version) {
        return jdbc.sql("""
                        INSERT INTO policy_versions (document_key, version, source_path, effective_from, effective_to)
                        VALUES (:documentKey, :version, :sourcePath, :effectiveFrom, :effectiveTo)
                        ON CONFLICT (document_key, version) DO UPDATE SET
                            source_path = EXCLUDED.source_path,
                            effective_from = EXCLUDED.effective_from,
                            effective_to = EXCLUDED.effective_to
                        RETURNING id
                        """)
                .param("documentKey", version.documentKey())
                .param("version", version.version())
                .param("sourcePath", version.file())
                .param("effectiveFrom", version.effectiveFrom(), Types.DATE)
                .param("effectiveTo", version.effectiveTo(), Types.DATE)
                .query(Long.class)
                .single();
    }

    private void saveSection(long versionId, int position, PolicyDocument.Section section) {
        jdbc.sql("""
                        INSERT INTO policy_chunks (version_id, section_index, heading, content, embedding)
                        VALUES (:versionId, :position, :heading, :content, CAST(:embedding AS vector))
                        ON CONFLICT (version_id, section_index) DO UPDATE SET
                            heading = EXCLUDED.heading,
                            content = EXCLUDED.content,
                            embedding = EXCLUDED.embedding
                        """)
                .param("versionId", versionId)
                .param("position", position)
                .param("heading", section.heading())
                .param("content", section.content())
                .param("embedding", Arrays.toString(section.embedding()))
                .update();
    }

    List<PolicySearchService.Match> findClosest(float[] embedding, LocalDate purchaseDate) {
        return jdbc.sql("""
                        SELECT c.id, v.source_path, c.heading, c.content,
                               c.embedding <=> CAST(:embedding AS vector) AS distance
                        FROM policy_chunks c
                        JOIN policy_versions v ON v.id = c.version_id
                        WHERE v.effective_from <= :purchaseDate
                          AND (v.effective_to IS NULL OR :purchaseDate < v.effective_to)
                        ORDER BY distance, c.id
                        LIMIT 3
                        """)
                .param("embedding", Arrays.toString(embedding))
                .param("purchaseDate", purchaseDate, Types.DATE)
                .query((row, index) -> new PolicySearchService.Match(
                        row.getLong("id"),
                        row.getString("source_path"),
                        row.getString("heading"),
                        row.getString("content"),
                        row.getDouble("distance")
                ))
                .list();
    }
}
