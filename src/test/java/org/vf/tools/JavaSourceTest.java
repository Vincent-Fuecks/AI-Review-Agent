package org.vf.tools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaSourceTest {

    @Test
    void extractsMethodIgnoringBracesInStringsAndComments() {
        String source = """
                public class A {
                    public void first() {
                        System.out.println("}");
                        // {
                        String s = "/* } */";
                    }

                    public String calculateTotal() {
                        String brace = "{";
                        return brace; /* } */
                    }
                }
                """;
        String method = JavaSource.extractMethod(source, "calculateTotal");

        assertNotNull(method);
        assertTrue(method.startsWith("    public String calculateTotal()"));
        assertTrue(method.contains("String brace = \"{\";"));
        assertTrue(method.contains("return brace;"));
        assertTrue(method.contains("/* } */"));
        assertFalse(method.contains("first"));
    }

    @Test
    void ignoresCallSitesBeforeTheDeclaration() {
        String source = """
                class Cart {
                    void checkout() {
                        System.out.println(calculateTotal());
                    }

                    public double calculateTotal() {
                        return 1.0;
                    }
                }
                """;
        String method = JavaSource.extractMethod(source, "calculateTotal");

        assertNotNull(method);
        assertTrue(method.startsWith("    public double calculateTotal()"));
        assertFalse(method.contains("checkout"));
    }

    @Test
    void returnsNullWhenMethodNotFound() {
        assertNull(JavaSource.extractMethod("class A { void x() {} }", "missing"));
    }

    @Test
    void returnsNullForCommentOnlyMention() {
        String source = """
                class A {
                    // calculateTotal() is used below
                    void x() {}
                }
                """;
        assertNull(JavaSource.extractMethod(source, "calculateTotal"));
    }
}
