package io.github.shtaigen.reshima.group;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/**
 * Random invite codes (BR-15, ADR-007): {@link InviteCode#LENGTH} characters of {@link InviteCode#ALPHABET}
 * from {@link SecureRandom}, 50 bits. Its own bean, so API tests can supply codes ({@code ApiTest.CODES}).
 */
@Component("inviteCodeGenerator")
public class InviteCodeGenerator {

    private final SecureRandom random = new SecureRandom();

    public String next() {
        StringBuilder code = new StringBuilder(InviteCode.LENGTH);
        for (int i = 0; i < InviteCode.LENGTH; i++) {
            code.append(InviteCode.ALPHABET.charAt(random.nextInt(InviteCode.ALPHABET.length())));
        }
        return code.toString();
    }
}
