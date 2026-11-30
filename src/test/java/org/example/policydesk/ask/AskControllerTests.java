package org.example.policydesk.ask;

import java.time.LocalDate;
import java.util.List;

import org.example.policydesk.policy.PolicySearchService;
import org.example.policydesk.policy.PolicySearchService.Match;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.ResourceAccessException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AskControllerTests {

    private static final String QUESTION = "Чи можна повернути товар?";
    private static final LocalDate PURCHASE_DATE = LocalDate.of(2026, 7, 1);
    private static final String REQUEST = """
            {"question":"  Чи можна повернути товар?  ","purchaseDate":"2026-07-01"}
            """;

    private final PolicySearchService search = mock(PolicySearchService.class);
    private final ChatModel model = mock(ChatModel.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new AskController(new AskService(search, ChatClient.builder(model))))
            .build();

    @Test
    void returnsOriginalQuoteForTheSelectedMatchOnce() throws Exception {
        givenMatches();
        givenModelReply("""
                {"answer":"Так.","sourceIds":[2,2],"quote":"Неавторизована цитата"}
                """);

        request(REQUEST)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANSWERED"))
                .andExpect(jsonPath("$.answer").value("Так. Строк повернення становить 30 днів."))
                .andExpect(jsonPath("$.sources.length()").value(1))
                .andExpect(jsonPath("$.sources[0].document").value("returns-v2.md"))
                .andExpect(jsonPath("$.sources[0].section").value("Строк повернення"))
                .andExpect(jsonPath("$.sources[0].quote").value("Строк повернення становить 30 днів."));
    }

    @Test
    void rejectsAnAnswerWithAnUnknownSourceId() throws Exception {
        givenMatches();
        givenModelReply("""
                {"answer":"Так.","sourceIds":[2,99]}
                """);

        request(REQUEST)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSUFFICIENT_EVIDENCE"))
                .andExpect(jsonPath("$.sources").isEmpty());
    }

    @Test
    void returnsInsufficientEvidenceForAnEmptyModelAnswer() throws Exception {
        givenMatches();
        givenModelReply("""
                {"answer":"","sourceIds":[]}
                """);

        request(REQUEST)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSUFFICIENT_EVIDENCE"))
                .andExpect(jsonPath("$.sources").isEmpty());
    }

    @Test
    void skipsChatWhenSearchFindsNoContext() throws Exception {
        when(search.search(QUESTION, PURCHASE_DATE)).thenReturn(List.of());

        request(REQUEST)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSUFFICIENT_EVIDENCE"))
                .andExpect(jsonPath("$.sources").isEmpty());
        verifyNoInteractions(model);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"question\":\" \",\"purchaseDate\":\"2026-07-01\"}",
            "{\"question\":\"Повернення\",\"purchaseDate\":\"invalid\"}",
            "{\"question\":\"Повернення\"}"
    })
    void rejectsInvalidRequestsBeforeSearch(String input) throws Exception {
        request(input).andExpect(status().isBadRequest());
        verifyNoInteractions(search, model);
    }

    @Test
    void reportsMalformedModelOutputAsBadGateway() throws Exception {
        givenMatches();
        givenModelReply("invalid JSON");

        request(REQUEST)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502));
    }

    @Test
    void reportsUnavailableOllamaAsServiceUnavailable() throws Exception {
        when(search.search(QUESTION, PURCHASE_DATE)).thenThrow(new ResourceAccessException("offline"));

        request(REQUEST)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));
        verifyNoInteractions(model);
    }

    private ResultActions request(String input) throws Exception {
        return mvc.perform(post("/ask").contentType(MediaType.APPLICATION_JSON).content(input));
    }

    private void givenMatches() {
        when(search.search(QUESTION, PURCHASE_DATE)).thenReturn(List.of(
                new Match(31, "returns-v2.md", "Стан товару", "Товар має бути невикористаним.", 0.1),
                new Match(85, "returns-v2.md", "Строк повернення", "Строк повернення становить 30 днів.", 0.2)
        ));
    }

    private void givenModelReply(String text) {
        when(model.getOptions()).thenReturn(OllamaChatOptions.builder().model("test").build());
        when(model.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
    }
}
