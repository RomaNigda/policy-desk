package org.example.policydesk.policy;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.DefaultApplicationArguments;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PolicyImporterTests {

    private final EmbeddingModel embeddings = mock(EmbeddingModel.class);
    private final PolicyRepository repository = mock(PolicyRepository.class);
    private final PolicyImporter importer = new PolicyImporter(new JsonMapper(), embeddings, repository);

    @Test
    void importsMarkdownByHeadingWithItsManifestDates() throws Exception {
        when(embeddings.embed(anyList())).thenAnswer(call -> {
            List<String> inputs = call.getArgument(0);
            return inputs.stream().map(input -> new float[]{input.length()}).toList();
        });

        importer.run(new DefaultApplicationArguments());

        ArgumentCaptor<List<PolicyDocument>> documents = ArgumentCaptor.captor();
        verify(repository).saveAll(documents.capture());
        List<PolicyDocument> imported = documents.getValue();
        assertThat(imported).hasSize(4);
        assertThat(imported.stream().mapToInt(document -> document.sections().size()).sum()).isEqualTo(15);

        PolicyDocument oldReturns = imported.stream()
                .filter(document -> document.version().file().equals("returns-v1.md"))
                .findFirst().orElseThrow();
        assertThat(oldReturns.version().effectiveTo()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(oldReturns.sections()).extracting(PolicyDocument.Section::heading).containsExactly(
                "Строк повернення",
                "Стан товару",
                "Підтвердження покупки",
                "Товари за індивідуальним замовленням"
        );
        var firstSection = oldReturns.sections().getFirst();
        assertThat(firstSection.content()).contains("14 календарних днів").doesNotContain("##");
        assertThat(firstSection.embedding()).containsExactly(
                (float) (firstSection.heading() + "\n\n" + firstSection.content()).length()
        );
    }

    @Test
    void avoidsWritingAnyDocumentsWhenEmbeddingBatchIsIncomplete() {
        when(embeddings.embed(anyList())).thenReturn(List.of());

        assertThatThrownBy(() -> importer.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected embedding count");
        verifyNoInteractions(repository);
    }
}
