package org.example.policydesk.policy;

import java.time.LocalDate;
import java.util.List;

record PolicyDocument(Version version, List<Section> sections) {

    record Version(
            String documentKey,
            int version,
            String file,
            LocalDate effectiveFrom,
            LocalDate effectiveTo
    ) {
    }

    record Section(String heading, String content, float[] embedding) {
    }
}
