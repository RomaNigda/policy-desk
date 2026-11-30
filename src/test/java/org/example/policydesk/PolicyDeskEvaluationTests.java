package org.example.policydesk;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.assertj.core.api.SoftAssertions;
import org.example.policydesk.policy.PolicySearchService;
import org.example.policydesk.policy.PolicySearchService.Match;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "policy.eval.live", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
@Import(PostgresTestConfiguration.class)
@ActiveProfiles("import")
class PolicyDeskEvaluationTests {

    @LocalServerPort
    private int port;

    @Autowired
    private PolicySearchService search;

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void evaluatesRetrievalAndAnswersWithLocalOllama() throws Exception {
        var cases = jsonMapper.readValue(Path.of("eval", "cases.json").toFile(), Cases.class).cases();
        assertThat(cases).isNotEmpty();
        var checks = new SoftAssertions();
        int known = 0;
        int retrievalHits = 0;
        int unknown = 0;
        int insufficientEvidence = 0;

        try (HttpClient client = HttpClient.newHttpClient()) {
            for (EvaluationCase sample : cases) {
                String caseId = sample.id();
                boolean answerable = !sample.expectedSources().isEmpty();
                List<Match> retrieved = List.of();
                if (answerable) {
                    known++;
                    retrieved = search.search(sample.question(), sample.purchaseDate());
                    boolean hit = containsExpectedSources(sample, retrieved);
                    checks.assertThat(hit).as("%s expected sources in top three", caseId).isTrue();
                    if (hit) {
                        retrievalHits++;
                    }
                } else {
                    unknown++;
                }

                var response = ask(client, sample);
                checks.assertThat(response.statusCode()).as("%s HTTP status", caseId).isEqualTo(200);
                if (response.statusCode() != 200) {
                    System.out.printf("%s | HTTP %d | %s%n", caseId, response.statusCode(), response.body());
                    continue;
                }

                var answer = jsonMapper.readValue(response.body(), ApiAnswer.class);
                checks.assertThat(answer.status()).as("%s outcome", caseId).isEqualTo(sample.expectedStatus());
                checks.assertThat(answer.answer()).as("%s answer", caseId).isNotBlank();
                if (answerable) {
                    checkAnswer(sample, answer, retrieved, checks);
                } else {
                    if ("INSUFFICIENT_EVIDENCE".equals(answer.status()) && answer.sources().isEmpty()) {
                        insufficientEvidence++;
                    }
                    checks.assertThat(answer.sources()).as("%s cites no sources", caseId).isEmpty();
                }
                System.out.printf("%s | %s | %s%n", caseId, answer.status(), answer.answer());
            }
        }

        System.out.printf("Retrieval hit@3: %d/%d; insufficient evidence: %d/%d%n",
                retrievalHits, known, insufficientEvidence, unknown);
        checks.assertAll();
    }

    private boolean containsExpectedSources(EvaluationCase sample, List<Match> retrieved) {
        List<Citation> citations = retrieved.stream()
                .map(match -> new Citation(match.document(), match.section()))
                .toList();
        return citations.containsAll(sample.expectedSources());
    }

    private HttpResponse<String> ask(HttpClient client, EvaluationCase sample) throws Exception {
        String body = jsonMapper.writeValueAsString(new AskRequest(sample.question(), sample.purchaseDate()));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ask"))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void checkAnswer(EvaluationCase sample, ApiAnswer answer, List<Match> retrieved, SoftAssertions checks) {
        String caseId = sample.id();
        List<Citation> citations = answer.sources().stream()
                .map(source -> new Citation(source.document(), source.section()))
                .toList();
        checks.assertThat(citations).as("%s expected citations", caseId).containsAll(sample.expectedSources());
        for (ApiSource source : answer.sources()) {
            checks.assertThat(retrieved).as("%s exact quote", caseId).anyMatch(match ->
                    match.document().equals(source.document()) && match.section().equals(source.section())
                            && match.content().equals(source.quote())
            );
        }
        String normalized = Objects.toString(answer.answer(), "").toLowerCase(Locale.ROOT);
        if (sample.expectedAnswerDecision() != null) {
            Pattern decision = Pattern.compile("(?U)\\b" + Pattern.quote(sample.expectedAnswerDecision()) + "\\b");
            checks.assertThat(decision.matcher(normalized).find()).as("%s decision", caseId).isTrue();
        }
        for (String text : sample.expectedAnswerFragments()) {
            checks.assertThat(normalized).as("%s answer content", caseId).contains(text);
        }
    }

    private record Cases(List<EvaluationCase> cases) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record EvaluationCase(
            String id,
            String question,
            LocalDate purchaseDate,
            String expectedStatus,
            String expectedAnswerDecision,
            List<String> expectedAnswerFragments,
            List<Citation> expectedSources
    ) {
    }

    private record Citation(String document, String section) {
    }

    private record AskRequest(String question, LocalDate purchaseDate) {
    }

    private record ApiAnswer(String status, String answer, List<ApiSource> sources) {
    }

    private record ApiSource(String document, String section, String quote) {
    }
}
