package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolRegistryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Tool dummy(String name) {
        return new Tool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return "dummy";
            }

            @Override
            public JsonNode parametersSchema() {
                return MAPPER.createObjectNode();
            }

            @Override
            public JsonNode execute(JsonNode arguments) {
                return MAPPER.createObjectNode();
            }
        };
    }

    @Test
    void returnsRegisteredTool() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(dummy("get_file"));
        assertTrue(registry.get("get_file").isPresent());
        assertEquals("get_file", registry.get("get_file").orElseThrow().name());
    }

    @Test
    void returnsEmptyForUnknownTool() {
        ToolRegistry registry = new ToolRegistry();
        assertTrue(registry.get("nope").isEmpty());
    }

    @Test
    void listsAllToolsInRegistrationOrder() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(dummy("a"));
        registry.register(dummy("b"));
        assertEquals(2, registry.all().size());
        assertEquals("a", registry.all().get(0).name());
        assertEquals("b", registry.all().get(1).name());
    }
}
