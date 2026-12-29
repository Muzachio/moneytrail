package io.github.muzachio.moneytrail.notifications.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.GeneralSecurityException;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;

class MessageEncryptionProperties {

    /**
     * Every try makes keys of its own, for the message and for the device: about one coordinate in 128
     * starts with a zero byte, which a number loses and the format must keep.
     */
    @Property
    void aDeviceReadsBackWhateverWasEncryptedForIt(
            @ForAll @Size(max = MessageEncryption.MAX_MESSAGE_LENGTH) byte[] message) throws GeneralSecurityException {
        TestDevice device = new TestDevice();

        assertThat(device.decrypt(MessageEncryption.encrypt(message, device.keys())))
                .isEqualTo(message);
    }
}
