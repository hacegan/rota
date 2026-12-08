package dev.rota.aws;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** ADR 0010: the S3 client only ever talks to an explicit, non-AWS endpoint (LocalStack). */
class AwsEndpointGuardTest {

    @Test
    void localStackEndpointsAreAccepted() {
        assertEquals("http://127.0.0.1:4566", AwsConfiguration.localEndpoint("http://127.0.0.1:4566").toString());
        assertEquals("localhost", AwsConfiguration.localEndpoint(" http://localhost:49153 ").getHost());
    }

    @Test
    void realAwsAndMissingEndpointsAreRefused() {
        for (String endpoint : new String[] {"https://s3.amazonaws.com", "https://s3.eu-west-1.amazonaws.com",
                "https://bucket.s3.cn-north-1.amazonaws.com.cn", "https://s3.dualstack.us-east-1.api.aws",
                "", "   ", "localhost:4566", "ftp://127.0.0.1:4566", "http://", "not a uri"}) {
            assertThrows(IllegalStateException.class, () -> AwsConfiguration.localEndpoint(endpoint), endpoint);
        }
        assertThrows(IllegalStateException.class, () -> AwsConfiguration.localEndpoint(null));
    }
}
