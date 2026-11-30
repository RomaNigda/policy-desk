package org.example.policydesk.ask;

import java.time.LocalDate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;

@RestController
class AskController {

    private final AskService service;

    AskController(AskService service) {
        this.service = service;
    }

    @PostMapping("/ask")
    AskService.Answer ask(@Valid @RequestBody AskRequest request) {
        return service.ask(request.question().strip(), request.purchaseDate());
    }

    @ExceptionHandler({RestClientException.class, TransientAiException.class, NonTransientAiException.class})
    ProblemDetail ollamaUnavailable() {
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.SERVICE_UNAVAILABLE, "Локальна модель Ollama тимчасово недоступна."
        );
    }

    @ExceptionHandler(AskService.InvalidModelResponseException.class)
    ProblemDetail invalidOllamaResponse() {
        return ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_GATEWAY, "Ollama не повернула відповідь у потрібному форматі."
        );
    }

    record AskRequest(@NotBlank @Size(max = 1000) String question, @NotNull LocalDate purchaseDate) {
    }
}
