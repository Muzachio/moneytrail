package io.github.muzachio.moneytrail.imports.internal;

/** What splits a file's columns. When two fit a file equally well, the first one here is taken. */
enum Separator {
    SEMICOLON(';'),
    TAB('\t'),
    COMMA(',');

    private final char character;

    Separator(char character) {
        this.character = character;
    }

    char character() {
        return character;
    }
}
