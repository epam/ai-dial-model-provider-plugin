package com.epam.aidial.provider.translation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class DataUrlTest {

    @Test
    void readAndWrittenBack() {
        var url = DataUrl.parse("data:image/png;base64,AAA=").orElseThrow();
        assertEquals(new DataUrl("image/png", "AAA="), url);
        assertEquals("data:image/png;base64,AAA=", url.write());
    }

    @Test
    void theMediaTypeMayBeMissing() {
        assertEquals(Optional.of(new DataUrl("", "AAA")), DataUrl.parse("data:;base64,AAA"));
    }

    @Test
    void anythingElseIsNoDataUrl() {
        for (String url : new String[] {"https://x/a.png", "data:text/plain,hello", "AAA", ""}) {
            assertTrue(DataUrl.parse(url).isEmpty(), url);
        }
    }
}
