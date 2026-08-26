package org.vf.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ReviewResultJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    @Test
    void serializesFindingLikeTheAcExample() throws Exception {
        ReviewResult result = new ReviewResult(
                List.of(new Finding(Severity.HIGH, "src/main/java/PaymentService.java", 42,
                        "Possible NullPointerException", "The customer can be null at this point.",
                        "Validate the customer before accessing it.")),
                null, null);

        String json = MAPPER.writeValueAsString(result);
        assertEquals("""
                {"findings":[{"severity":"HIGH","file":"src/main/java/PaymentService.java",\
                "line":42,"title":"Possible NullPointerException",\
                "description":"The customer can be null at this point.",\
                "recommendation":"Validate the customer before accessing it."}]}\
                """, json);
    }

    @Test
    void emptyResultSerializesToEmptyFindings() throws Exception {
        assertEquals("{\"findings\":[]}", MAPPER.writeValueAsString(ReviewResult.empty()));
    }

    @Test
    void omitsNullLineAndNullMetadata() throws Exception {
        String json = MAPPER.writeValueAsString(new ReviewResult(
                List.of(new Finding(Severity.LOW, "f.java", null, "t", "d", "r")), null, null));
        assertFalse(json.contains("line"));
        assertFalse(json.contains("incomplete"));
        assertFalse(json.contains("error"));
    }
}
