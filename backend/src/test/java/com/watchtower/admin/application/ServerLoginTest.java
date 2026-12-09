package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ServerLoginTest {

    @Test
    void toStringHidesThePassword() {
        ServerLogin login = new ServerLogin("192.0.2.1", 22, "ops", "s3cret-pw", "SHA256:abc");

        assertThat(login.toString()).contains("192.0.2.1:22").contains("ops");
        assertThat(login.toString()).doesNotContain("s3cret-pw").doesNotContain("SHA256:abc");
    }
}
