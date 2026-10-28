package com.api.orangesentinel.motor.client;

import java.math.BigDecimal;
import java.time.Instant;

import com.api.orangesentinel.motor.model.enums.Classificacao;
import com.api.orangesentinel.motor.model.enums.StatusAlerta;
import com.api.orangesentinel.motor.model.enums.StatusConta;
import com.api.orangesentinel.motor.model.enums.TipoTransacao;

/**
 * Contrato da API interna do serviço banco ({@code /internal/**}).
 */
public final class BancoDtos {

	private BancoDtos() {
	}

	/** Conta como o banco a conhece (inclui o último risco calculado, que o motor grava de volta). */
	public record ContaInfo(Long id, Long usuarioId, String agencia, String numero, String titular, StatusConta status,
			Integer scoreRisco, Classificacao classificacaoRisco, Instant analisadoEm, Instant criadaEm) {
	}

	/** Resultado da análise de uma conta; {@code sobAnalise} pede ao banco para suspender a conta. */
	public record ContaRisco(Long contaId, int score, Classificacao classificacao, Instant analisadoEm,
			boolean sobAnalise) {
	}

	public record DecisaoFraude(StatusAlerta decisao, Long alertaId) {
	}

	public record ResultadoDecisao(int estornadas, int liberadas) {
	}

	public record ContaSimulada(Long usuarioId, String titular, BigDecimal saldo, Instant criadaEm,
			String emailChave) {
	}

	public record TransacaoSimulada(Long origemId, Long destinoId, BigDecimal valor, TipoTransacao tipo,
			String descricao, Instant timestamp) {
	}

}
