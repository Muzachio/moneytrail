package io.github.muzachio.moneytrail.notifications.internal;

/**
 * The example message of RFC 8291 (section 5 and appendix A), published there with every key and
 * value: nothing here is, or ever was, a secret.
 */
public final class RfcExample {

    static final String MESSAGE = "When I grow up, I want to be a watermelon";
    static final String DEVICE_PUBLIC_KEY =
            "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    static final String DEVICE_SECRET = "BTBZMqHH6r4Tts7J_aSIgg";
    static final String SENDER_PUBLIC_KEY =
            "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    static final String SENDER_PRIVATE_KEY = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
    /** As the setting {@code moneytrail.push.keys} has a pair, for the tests that need one. */
    public static final String SENDER_PAIR = SENDER_PUBLIC_KEY + "." + SENDER_PRIVATE_KEY;

    static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
    static final String BODY = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml"
            + "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT"
            + "pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN";

    private RfcExample() {}
}
