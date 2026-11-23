package work.osmosis.cart;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Naming a new list or renaming something ends with the keyboard put away, so its key reads Done, and Enter
 * while a word is still being composed (Chinese, Japanese) picks the word instead of saving half a name.
 */
class ReturnKeyTest {

    @Test
    void namingKeysReadDoneAndWaitForAWordBeingComposed() throws Exception {
        String page = Files.readString(Path.of("src/main/resources/static/index.html"));
        assertTrue(page.contains("input.placeholder = 'New list…';\n      input.enterKeyHint = 'done';"), "a new list's key should read Done");
        assertTrue(page.contains("input.maxLength = 200;\n    input.enterKeyHint = 'done';"), "a rename's key should read Done");
        int guarded = page.split("if \\(e.isComposing\\) \\{ return; \\}\n\\s*if \\(e.key === 'Enter'\\) \\{ e.preventDefault\\(\\); finish\\(true\\); \\}", -1).length - 1;
        assertTrue(guarded == 2, "both naming fields should skip a word being composed, found " + guarded);
    }
}
