package com.lexvay.document;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What a file may be called: a name that is shown to people cannot hide what it is or break the line it is on (SEC-4). */
class DocumentFileNameTest {

    private static final byte[] CONTENT = {1};

    @ParameterizedTest(name = "U+{0} in a name is refused")
    @ValueSource(strings = {"0000", "0007", "000A", "001B", "007F", "0085", "009F", "061C", "200E", "200F", "202A", "202B", "202C", "202D",
            "202E", "2066", "2067", "2068", "2069"})
    void aControlOrReorderingCharacterIsRefused(String codePoint) {
        String name = "syllabus" + new String(Character.toChars(Integer.parseInt(codePoint, 16))) + "fdp.pdf";

        assertThatThrownBy(() -> DocumentService.requireUsableFile(name, CONTENT)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no control characters");
    }

    @ParameterizedTest(name = "{0} is a usable name")
    @ValueSource(strings = {"syllabus.pdf", "Plan de estudios 2026.pdf", "études.docx", "学程.txt", "emoji 👍.txt",
            "a‍b.txt", "שלום.pdf"})
    void ordinaryNamesInAnyScriptAreAccepted(String name) {
        assertThatCode(() -> DocumentService.requireUsableFile(name, CONTENT)).doesNotThrowAnyException();
    }
}
