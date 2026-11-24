package com.api.orangesentinel.motor.repository;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Operações em massa sobre os dados do motor ligados ao simulador (rótulos verdadeiros e o que foi gerado a partir
 * deles). JDBC em lote porque o simulador grava milhares de linhas de uma vez.
 */
@Repository
public class SimulacaoMotorRepository {

	private static final int TAMANHO_LOTE = 1000;

	private static final String CONTAS_SIMULADAS = "(select conta_id from rotulo_simulacao)";

	private final JdbcTemplate jdbc;

	public SimulacaoMotorRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public void inserirRotulos(List<Object[]> linhas) {
		String sql = "insert into rotulo_simulacao (conta_id, eh_laranja, cenario, rede) values (?, ?, ?, ?)";
		for (int i = 0; i < linhas.size(); i += TAMANHO_LOTE) {
			jdbc.batchUpdate(sql, new ArrayList<>(linhas.subList(i, Math.min(linhas.size(), i + TAMANHO_LOTE))));
		}
	}

	/** Remove alertas, análises e rótulos das contas simuladas. */
	public void limpar() {
		jdbc.update("delete from alerta_fraude where conta_id in " + CONTAS_SIMULADAS);
		jdbc.update("delete from analise_risco where conta_id in " + CONTAS_SIMULADAS);
		jdbc.update("delete from rotulo_simulacao");
	}

}
