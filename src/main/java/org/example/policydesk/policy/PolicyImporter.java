package org.example.policydesk.policy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("import")
class PolicyImporter implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PolicyImporter.class);
    private static final String POLICIES = "policies/";
    private static final Pattern SECTION_HEADING = Pattern.compile("^ {0,3}##[ \\t]+(.+)$", Pattern.MULTILINE);

    private final JsonMapper jsonMapper;
    private final EmbeddingModel embeddingModel;
    private final PolicyRepository repository;

    PolicyImporter(JsonMapper jsonMapper, EmbeddingModel embeddingModel, PolicyRepository repository) {
        this.jsonMapper = jsonMapper;
        this.embeddingModel = embeddingModel;
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        Manifest manifest;
        try (var input = new ClassPathResource(POLICIES + "manifest.json").getInputStream()) {
            manifest = jsonMapper.readValue(input, Manifest.class);
        }

        List<PolicyDocument> documents = new ArrayList<>();
        for (PolicyDocument.Version version : manifest.documents()) {
            documents.add(index(version));
        }

        repository.saveAll(documents);
        int sectionCount = documents.stream().mapToInt(document -> document.sections().size()).sum();
        log.info("Imported {} policy versions and {} sections", documents.size(), sectionCount);
    }

    private PolicyDocument index(PolicyDocument.Version version) throws IOException {
        var resource = new ClassPathResource(POLICIES + version.file());
        String markdown = resource.getContentAsString(StandardCharsets.UTF_8);
        List<MatchResult> headings = SECTION_HEADING.matcher(markdown).results().toList();
        if (headings.isEmpty()) {
            throw new IllegalArgumentException("No policy sections found in " + version.file());
        }

        List<SectionText> sections = new ArrayList<>();
        for (int index = 0; index < headings.size(); index++) {
            MatchResult heading = headings.get(index);
            int end = index + 1 < headings.size() ? headings.get(index + 1).start() : markdown.length();
            String title = heading.group(1).strip();
            String content = markdown.substring(heading.end(), end).strip();
            if (title.isEmpty() || content.isEmpty()) {
                throw new IllegalArgumentException("Empty policy section in " + version.file());
            }
            sections.add(new SectionText(title, content));
        }

        List<String> inputs = sections.stream()
                .map(section -> section.heading() + "\n\n" + section.content())
                .toList();
        List<float[]> embeddings = embeddingModel.embed(inputs);
        if (embeddings.size() != sections.size()) {
            throw new IllegalStateException("Ollama returned an unexpected embedding count for " + version.file());
        }

        List<PolicyDocument.Section> indexed = new ArrayList<>();
        for (int index = 0; index < sections.size(); index++) {
            SectionText section = sections.get(index);
            indexed.add(new PolicyDocument.Section(section.heading(), section.content(), embeddings.get(index)));
        }
        return new PolicyDocument(version, indexed);
    }

    private record Manifest(List<PolicyDocument.Version> documents) {
    }

    private record SectionText(String heading, String content) {
    }
}
