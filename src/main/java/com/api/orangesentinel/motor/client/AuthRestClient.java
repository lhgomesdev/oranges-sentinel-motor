package com.api.orangesentinel.motor.client;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class AuthRestClient implements AuthClient {


	private final RestClient client;

	public AuthRestClient(@Value("${app.auth.url}") String url, @Value("${app.internal.chave:}") String chave,
			@Value("${app.auth.timeout:PT90S}") Duration timeout) {
		this.client = ServicoHttp.criar(url, chave, timeout);
	}

	@Override
	public List<Long> criarSimulados(String senha, List<UsuarioSimulado> usuarios) {
		// O auth recusa uma segunda geração enquanto houver simulados; por isso a criação é uma só chamada.
		IdsResponse resp = client.post()
			.uri("/internal/usuarios/simulados")
			.body(Map.of("senha", senha, "usuarios", new ArrayList<>(usuarios)))
			.retrieve()
			.body(IdsResponse.class);
		return resp.ids();
	}

	@Override
	public int removerSimulados() {
		Map<String, Integer> resp = client.delete()
			.uri("/internal/usuarios/simulados")
			.retrieve()
			.body(new ParameterizedTypeReference<Map<String, Integer>>() {
			});
		return resp == null ? 0 : resp.getOrDefault("removidos", 0);
	}

	record IdsResponse(List<Long> ids) {
	}

}
