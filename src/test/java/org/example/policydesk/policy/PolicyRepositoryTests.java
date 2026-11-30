package org.example.policydesk.policy;

import java.time.LocalDate;
import java.util.List;

import org.example.policydesk.PostgresTestConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(PostgresTestConfiguration.class)
@Transactional
class PolicyRepositoryTests {

    private static final LocalDate SWITCH_DATE = LocalDate.of(2026, 7, 1);
    private static final LocalDate FIRST_DATE = LocalDate.of(2026, 1, 1);

    @Autowired
    private PolicyRepository repository;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void filtersBeforeRankingAndSwitchesEditionAtTheBoundary() {
        repository.saveAll(List.of(
                new PolicyDocument(
                        new PolicyDocument.Version("returns", 1, "returns-v1.md", FIRST_DATE, SWITCH_DATE),
                        List.of(new PolicyDocument.Section("Строк", "14 днів", vector(1, 0)))
                ),
                new PolicyDocument(
                        new PolicyDocument.Version("returns", 2, "returns-v2.md", SWITCH_DATE, null),
                        List.of(
                                new PolicyDocument.Section("Стан", "Упаковка", vector(0, 1)),
                                new PolicyDocument.Section("Строк", "30 днів", vector(1, 0))
                        )
                )
        ));

        assertThat(repository.findClosest(vector(1, 0), SWITCH_DATE.minusDays(1)))
                .extracting(PolicySearchService.Match::content)
                .containsExactly("14 днів");
        assertThat(repository.findClosest(vector(1, 0), SWITCH_DATE))
                .extracting(PolicySearchService.Match::content)
                .containsExactly("30 днів", "Упаковка");
        assertThat(repository.findClosest(vector(1, 0), FIRST_DATE.minusDays(1))).isEmpty();
    }

    @Test
    void reimportPreservesVersionsAndSectionIds() throws Exception {
        EmbeddingModel embeddings = mock(EmbeddingModel.class);
        when(embeddings.embed(anyList())).thenAnswer(call -> {
            List<String> inputs = call.getArgument(0);
            return inputs.stream().map(input -> vector(1, 0)).toList();
        });
        PolicyImporter importer = new PolicyImporter(jsonMapper, embeddings, repository);
        var arguments = new DefaultApplicationArguments();

        importer.run(arguments);
        List<Long> versions = jdbc.sql("SELECT id FROM policy_versions ORDER BY id").query(Long.class).list();
        List<Long> sections = jdbc.sql("SELECT id FROM policy_chunks ORDER BY id").query(Long.class).list();
        assertThat(versions).hasSize(4);
        assertThat(sections).hasSize(15);

        importer.run(arguments);

        assertThat(jdbc.sql("SELECT id FROM policy_versions ORDER BY id").query(Long.class).list())
                .isEqualTo(versions);
        assertThat(jdbc.sql("SELECT id FROM policy_chunks ORDER BY id").query(Long.class).list())
                .isEqualTo(sections);
    }

    private static float[] vector(float first, float second) {
        float[] values = new float[1024];
        values[0] = first;
        values[1] = second;
        return values;
    }
}
