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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GetCallersCalleesToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path repo;

    @Test
    void findsCallersScopedByClass() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("Customer.java"), """
                public class Customer {
                    public void deductBalance(double amount) { }
                }
                """);
        Files.writeString(repo.resolve("ShoppingCart.java"), """
                public class ShoppingCart {
                    private Customer customer = new Customer();
                    public void checkout() {
                        customer.deductBalance(10.0);
                    }
                }
                """);
        Files.writeString(repo.resolve("OrderService.java"), """
                public class OrderService {
                    public void deductBalance(double amount) { }
                }
                """);
        git("add", ".");
        git("commit", "-m", "fixture");

        GetCallersTool tool = new GetCallersTool(repo);
        JsonNode result = tool.execute(obj().put("path", "Customer.java").put("method", "deductBalance"));

        assertEquals(1, result.get("callers").size());
        assertTrue(result.get("callers").get(0).get("file").asText().endsWith("ShoppingCart.java"));
        assertTrue(result.get("callers").get(0).get("code").asText().contains("customer.deductBalance"));
    }

    @Test
    void findsCalleesOfMethod() throws Exception {
        initRepo();
        Files.writeString(repo.resolve("ShoppingCart.java"), """
                public class ShoppingCart {
                    public void checkout(double total) {
                        customer.deductBalance(total);
                        customer.addLoyaltyPoints((int) (total / 10));
                        System.out.println("done");
                    }
                }
                """);
        git("add", ".");
        git("commit", "-m", "fixture");

        GetCalleesTool tool = new GetCalleesTool(repo);
        JsonNode result = tool.execute(obj().put("path", "ShoppingCart.java").put("method", "checkout"));

        List<String> callees = new ArrayList<>();
        result.get("callees").forEach(n -> callees.add(n.asText()));
        assertTrue(callees.contains("deductBalance"));
        assertTrue(callees.contains("addLoyaltyPoints"));
        assertTrue(callees.contains("println"));
        assertFalse(callees.contains("checkout"));
        assertFalse(callees.contains("if"));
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
