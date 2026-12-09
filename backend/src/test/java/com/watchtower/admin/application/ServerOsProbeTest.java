package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.watchtower.admin.ssh.SshConnection.SshResult;
import org.junit.jupiter.api.Test;

class ServerOsProbeTest {

    @Test
    void linuxAndMacAnswerAsLinux() {
        assertThat(ServerOsProbe.fromUname(new SshResult("Linux\n", 0))).isEqualTo(ServerOs.LINUX);
        assertThat(ServerOsProbe.fromUname(new SshResult("Darwin\n", 0))).isEqualTo(ServerOs.LINUX);
    }

    @Test
    void unixLayersOnWindowsAnswerAsWindows() {
        assertThat(ServerOsProbe.fromUname(new SshResult("MINGW64_NT-10.0-14393\n", 0)))
                .isEqualTo(ServerOs.WINDOWS);
        assertThat(ServerOsProbe.fromUname(new SshResult("msys_nt-10.0\n", 0))).isEqualTo(ServerOs.WINDOWS);
        assertThat(ServerOsProbe.fromUname(new SshResult("CYGWIN_NT-10.0\n", 0)))
                .isEqualTo(ServerOs.WINDOWS);
    }

    @Test
    void noAnswerFromUnameIsNull() {
        assertThat(ServerOsProbe.fromUname(new SshResult("", 1))).isNull();
        assertThat(ServerOsProbe.fromUname(new SshResult("", 0))).isNull();
    }

    @Test
    void verOutputIsRecognised() {
        assertThat(ServerOsProbe.isWindowsVer(new SshResult("\r\nMicrosoft Windows [Version 10.0.14393]\r\n", 0)))
                .isTrue();
        assertThat(ServerOsProbe.isWindowsVer(new SshResult("ver: not found", 127)))
                .isFalse();
    }
}
