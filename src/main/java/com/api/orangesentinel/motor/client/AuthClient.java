package com.api.orangesentinel.motor.client;

import java.time.Instant;
import java.util.List;

/**
 * Acesso do motor ao serviço auth, usado apenas pelo simulador (clientes sintéticos).
 */
public interface AuthClient {

	record UsuarioSimulado(String nome, String cpf, String email, Instant criadoEm) {
	}

	/** Cria os usuários e devolve os ids na mesma ordem. */
	List<Long> criarSimulados(String senha, List<UsuarioSimulado> usuarios);

	/** Remove os usuários simulados; devolve quantos foram removidos. */
	int removerSimulados();

}
