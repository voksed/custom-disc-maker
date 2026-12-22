package dev.discmaker.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/** Real upload to the default host; runs only with DISC_LIVE=<path to an mp3>. */
@EnabledIfEnvironmentVariable(named = "DISC_LIVE", matches = ".+")
class LainLiveTest {
    @Test
    void uploadsAndDownloadsTheSameBytes() throws Exception {
        Path mp3 = Path.of(System.getenv("DISC_LIVE"));
        String link = Hosts.upload(mp3, "abcdef123456.mp3", s -> { }, () -> { });
        System.out.println("LIVE " + link);
        byte[] back = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
                .send(HttpRequest.newBuilder(URI.create(link)).header("User-Agent", "Java/21").build(),
                        HttpResponse.BodyHandlers.ofByteArray()).body();
        assertArrayEquals(Files.readAllBytes(mp3), back);
    }
}
