package io.github.muzachio.moneytrail.notifications.internal;

/**
 * What the service worker gets and shows ({@code frontend/public/push-sw.js} reads this as JSON, so the
 * two change together).
 *
 * @param tag the notification's topic: the screen shows one notification for each
 * @param path the page a tap opens
 * @param language the text's language, for a screen reader
 */
record PushMessage(String title, String body, String tag, String path, String language) {}
