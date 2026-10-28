package com.api.orangesentinel.motor.client;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.api.orangesentinel.motor.security.InternalKeyFilter;

/**
 * Monta o {@link RestClient} das chamadas entre serviços: URL base, chave interna e timeouts.
 */
final class ServicoHttp {

	private ServicoHttp() {
	}

	static RestClient criar(String url, String chave, Duration timeout) {
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().connectTimeout(timeout).build());
		factory.setReadTimeout(timeout);
		return RestClient.builder()
			.baseUrl(url)
			.requestFactory(factory)
			.defaultHeader(InternalKeyFilter.HEADER, chave)
			.build();
	}

}
