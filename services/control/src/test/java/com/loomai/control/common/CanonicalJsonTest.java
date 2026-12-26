package com.loomai.control.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CanonicalJsonTest {
    @Test
    void objectKeyOrderDoesNotChangeDigestButArrayOrderDoes() throws Exception {
        ObjectMapper json = new ObjectMapper();
        var a = json.readTree("{\"b\":1,\"a\":[1,2]}");
        var b = json.readTree("{\"a\":[1,2],\"b\":1}");
        var c = json.readTree("{\"a\":[2,1],\"b\":1}");
        assertThat(CanonicalJson.stringify(a)).isEqualTo(CanonicalJson.stringify(b));
        assertThat(CanonicalJson.sha256(a)).isEqualTo(CanonicalJson.sha256(b));
        assertThat(CanonicalJson.sha256(a)).isNotEqualTo(CanonicalJson.sha256(c));
    }
}
