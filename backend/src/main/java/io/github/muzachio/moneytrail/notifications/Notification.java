package io.github.muzachio.moneytrail.notifications;

/**
 * What a notification says and where it leads. It appears on a locked screen, where anyone can read
 * it, so its texts never show an amount (ADR-0022).
 *
 * @param topic what it is about, such as one threshold of one budget in one month: a notification with
 *     the topic of an earlier one replaces it instead of showing next to it, so one that is sent twice
 *     shows once
 * @param path the page of the app a tap opens, such as {@code /budgets}
 * @param english the text for a device where the app is in English
 * @param portuguese the text for a device where the app is in Portuguese
 */
public record Notification(String topic, String path, Text english, Text portuguese) {

    public record Text(String title, String body) {}
}
