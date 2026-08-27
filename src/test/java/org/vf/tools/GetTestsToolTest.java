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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GetTestsToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path repo;

    @Test
    void findsReferencingTests() throws Exception {
        initRepo();
        Path main = repo.resolve("src/main/java/com/store");
        Files.createDirectories(main);
        Files.writeString(main.resolve("ShoppingCart.java"), "public class ShoppingCart { }\n");

        Path test = repo.resolve("src/test/java/com/store");
        Files.createDirectories(test);
        Files.writeString(test.resolve("ShoppingCartTest.java"), """
                public class ShoppingCartTest {
                    @Test
                    void testCheckout() {
                        ShoppingCart cart = new ShoppingCart();
                    }
                }
                """);
        git("add", ".");
        git("commit", "-m", "with tests");

        GetTestsTool tool = new GetTestsTool(repo);
        JsonNode result = tool.execute(obj().put("path", "src/main/java/com/store/ShoppingCart.java"));

        assertEquals("ShoppingCart", result.get("class").asText());
        assertEquals(1, result.get("tests").size());
        String file = result.get("tests").get(0).get("file").asText();
        assertTrue(file.endsWith("ShoppingCartTest.java"));
        assertEquals(1, result.get("tests").get(0).get("methods").size());
    }

    @Test
    void returnsEmptyWhenNoTestsReferenceTheClass() throws Exception {
        initRepo();
        Path main = repo.resolve("src/main/java/com/store");
        Files.createDirectories(main);
        Files.writeString(main.resolve("ShoppingCart.java"), "public class ShoppingCart { }\n");

        Path test = repo.resolve("src/test/java/com/store");
        Files.createDirectories(test);
        Files.writeString(test.resolve("OtherTest.java"), """
                public class OtherTest {
                    @Test
                    void testOther() { }
                }
                """);
        git("add", ".");
        git("commit", "-m", "unrelated tests");

        GetTestsTool tool = new GetTestsTool(repo);
        JsonNode result = tool.execute(obj().put("path", "src/main/java/com/store/ShoppingCart.java"));
        assertEquals(0, result.get("tests").size());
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
