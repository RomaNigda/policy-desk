package org.example.policydesk.policy;

import java.time.LocalDate;
import java.util.List;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

@Service
public class PolicySearchService {

    private final EmbeddingModel embeddingModel;
    private final PolicyRepository repository;

    PolicySearchService(EmbeddingModel embeddingModel, PolicyRepository repository) {
        this.embeddingModel = embeddingModel;
        this.repository = repository;
    }

    public List<Match> search(String question, LocalDate purchaseDate) {
        return repository.findClosest(embeddingModel.embed(question), purchaseDate);
    }

    public record Match(long id, String document, String section, String content, double distance) {
    }
}
