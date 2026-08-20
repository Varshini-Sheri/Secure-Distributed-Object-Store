package com.verdictfs.server;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Wires the framework-free components (ServerState, ObjectStore) and the peer
 * HTTP client into the Spring context.
 */
@Configuration
public class VerdictFsConfig {

    @Bean
    public ServerState serverState(VerdictFsProperties props) {
        return new ServerState(props.getServerId(), props.getN(), props.getM(), props.getF());
    }

    @Bean
    public ObjectStore objectStore(VerdictFsProperties props) {
        return new ObjectStore(props.getDataDir());
    }

    /**
     * Plain blocking HTTP client (built on java.net.http.HttpClient) used for
     * server-to-server echo/ready calls. A 5s connect timeout means a dead
     * peer fails fast instead of hanging the calling thread.
     */
    @Bean
    public RestClient peerRestClient() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(factory).build();
    }
}
