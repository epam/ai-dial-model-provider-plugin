package com.epam.aidial.provider.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import org.junit.jupiter.api.Test;

class JsonSchemaTest {

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "kind")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = Foo.class, name = "foo"),
        @JsonSubTypes.Type(value = Bar.class, name = "bar")
    })
    sealed interface Choice {}

    record Foo(@JsonProperty("foo") int foo) implements Choice {}

    record Bar(@JsonProperty("bar") String bar) implements Choice {}

    @Test
    void anObjectRefusesWhatItDoesNotDeclare() {
        var schema = JsonSchema.of(Foo.class);

        assertFalse(schema.path("additionalProperties").asBoolean(true));
    }

    @Test
    void choiceBetweenTypesIsClosedByItsAlternativesNotAsWhole() {
        var schema = JsonSchema.of(Choice.class);

        assertFalse(schema.has("additionalProperties"));
        var alternatives = schema.path("anyOf");
        assertTrue(alternatives.isArray());
        assertEquals(2, alternatives.size());
        for (var alternative : alternatives) {
            assertFalse(alternative.path("additionalProperties").asBoolean(true));
        }
    }
}
