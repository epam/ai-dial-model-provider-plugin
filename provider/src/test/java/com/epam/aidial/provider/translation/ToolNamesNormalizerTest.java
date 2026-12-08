package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The alias is a value of its own, which the cases only see as a whole: its shape is pinned here. */
class ToolNamesNormalizerTest {

    @Test
    void nameTheApiTakesStaysAsItIs() {
        var names = new ToolNamesNormalizer();
        for (String name : new String[] {"f", "get_weather", "_x", "a-b", "A1", "x".repeat(64), ""}) {
            assertEquals(name, names.normalize(name));
            assertEquals(name, names.restore(name));
        }
    }

    @Test
    void aliasIsAtMost64CharactersOfAllowedOnes() {
        var names = new ToolNamesNormalizer();
        for (String name : new String[] {"a b", "1st", "x".repeat(65), "naïve ✓ tool", "😀😀", "-dash"}) {
            String alias = names.normalize(name);
            assertTrue(alias.matches("^[a-zA-Z_][a-zA-Z0-9_-]{0,63}$"), alias);
            assertEquals(name, names.restore(alias));
        }
    }

    @Test
    void aliasOfDigitOrDashLeadHasPrefix() {
        var names = new ToolNamesNormalizer();
        assertTrue(names.normalize("1st").startsWith("t_1st_"));
        assertTrue(names.normalize("-dash").startsWith("t_-dash_"));
    }

    @Test
    void namesThatDifferHaveAliasesThatDiffer() {
        var names = new ToolNamesNormalizer();
        assertNotEquals(names.normalize("a b"), names.normalize("a.b"));
        assertEquals(names.normalize("a b"), names.normalize("a b"));
    }

    @Test
    void aliasesAreNotSharedBetweenRequests() {
        String alias = new ToolNamesNormalizer().normalize("a b");
        assertEquals(alias, new ToolNamesNormalizer().restore(alias), "another request knows no alias of this one");
    }
}
