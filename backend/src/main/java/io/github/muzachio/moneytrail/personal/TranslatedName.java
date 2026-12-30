package io.github.muzachio.moneytrail.personal;

/**
 * What a category is called in each of the app's languages, for texts the backend writes itself. A
 * name the person typed is the same in both.
 */
public record TranslatedName(String english, String portuguese) {}
