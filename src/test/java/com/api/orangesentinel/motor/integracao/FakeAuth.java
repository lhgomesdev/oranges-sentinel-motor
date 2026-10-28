package com.api.orangesentinel.motor.integracao;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.api.orangesentinel.motor.client.AuthClient;

/** Auth em memória: só entrega ids para os usuários simulados. */
class FakeAuth implements AuthClient {

	private final AtomicLong proximoId = new AtomicLong(5000);

	private int criados;

	@Override
	public List<Long> criarSimulados(String senha, List<UsuarioSimulado> usuarios) {
		List<Long> ids = new ArrayList<>();
		usuarios.forEach(u -> ids.add(proximoId.incrementAndGet()));
		criados += usuarios.size();
		return ids;
	}

	@Override
	public int removerSimulados() {
		int n = criados;
		criados = 0;
		return n;
	}

}
