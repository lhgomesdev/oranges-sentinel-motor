package com.api.orangesentinel.motor.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import com.api.orangesentinel.motor.model.enums.Classificacao;
import com.api.orangesentinel.motor.model.enums.StatusConta;
import com.api.orangesentinel.motor.service.antifraude.PixRiskGuard.Acao;

/**
 * Contrato da avaliação de um Pix em tempo real. O banco envia os fatos que ele possui (status das contas e
 * recebimentos recentes da origem) e o motor decide, aplicando os parâmetros de risco vigentes.
 */
public final class AvaliacaoPixDtos {

	private AvaliacaoPixDtos() {
	}

	public record ContaPix(@NotNull Long id, @NotNull StatusConta status, Integer scoreRisco,
			Classificacao classificacaoRisco) {
	}

	/** Pix concluído recebido pela conta de origem pouco antes (janela de até 60 minutos). */
	public record Recebimento(@NotNull Long remetenteId, @NotNull BigDecimal valor, @NotNull Instant em) {
	}

	public record AvaliacaoPixRequest(@NotNull @Valid ContaPix origem, @NotNull @Valid ContaPix destino,
			@NotNull BigDecimal valor, @NotNull Instant agora, List<@Valid Recebimento> recebimentosOrigem) {

		public AvaliacaoPixRequest {
			recebimentosOrigem = recebimentosOrigem == null ? List.of() : recebimentosOrigem;
		}

	}

	/** {@code contaAlertadaId} é a conta que recebeu (ou atualizou) um alerta por causa deste Pix, se houve. */
	public record AvaliacaoPixResponse(Acao acao, Long contaAlertadaId, Integer score, List<String> motivos) {
	}

}
