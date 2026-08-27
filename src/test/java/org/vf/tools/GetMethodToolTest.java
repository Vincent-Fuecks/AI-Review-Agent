package org.vf.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GetMethodToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path repo;

    @Test
    void extractsSingleMethod() throws Exception {
        initRepo();
        String source = """
                public class Cart {
                    public void checkout() {
                        System.out.println("bye");
                    }

                    public double calculateTotal() {
                        String brace = "{";
                        return 1.0;
                    }
                }
                """;
        Files.writeString(repo.resolve("Cart.java"), source);
        git("add", ".");
        git("commit", "-m", "init");

        GetMethodTool tool = new GetMethodTool(repo);
        JsonNode result = tool.execute(obj().put("path", "Cart.java").put("method", "calculateTotal"));

        String content = result.get("content").asText();
        assertTrue(content.contains("public double calculateTotal()"));
        assertTrue(content.contains("String brace = \"{\";"));
        assertTrue(!content.contains("checkout"));
    }

    @Test
    void missingMethodYieldsToolError() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("Cart.java"), "class Cart { void x() {} }\n");
        git("add", ".");
        git("commit", "-m", "init");

        GetMethodTool tool = new GetMethodTool(repo);
        ToolException e = assertThrows(ToolException.class, () ->
                tool.execute(obj().put("path", "Cart.java").put("method", "nope")));
        assertTrue(e.getMessage().contains("Method not found"));
    }

    @Test
    void missingFileYieldsToolError() throws Exception {
        initRepo();
        GetMethodTool tool = new GetMethodTool(repo);
        assertThrows(ToolException.class, () ->
                tool.execute(obj().put("path", "Nope.java").put("method", "x")));
    }

    @Test
    void sensitiveFileIsRejected() throws Exception {
        initRepo();
        Files.writeString(repo.resolve(".env"), "KEY=sk-abcdefgh12345678\n");
        git("add", ".");
        git("commit", "-m", "env");

        GetMethodTool tool = new GetMethodTool(repo);
        ToolException e = assertThrows(ToolException.class, () ->
                tool.execute(obj().put("path", ".env").put("method", "x")));
        assertTrue(e.getMessage().contains("sensitive"));
    }

    private ObjectNode obj() {
        return MAPPER.createObjectNode();
    }

    private void initRepo() throws Exception {
        git("init", "-b", "master");
        git("config", "user.email", "test@test.de");
        git("config", "user.name", "test");
    }

    private void git(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", repo.toString()));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        if (process.exitValue() != 0) {
            fail("git " + String.join(" ", args) + " failed: " + output);
        }
    }
}
