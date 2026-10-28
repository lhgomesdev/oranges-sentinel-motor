package com.api.orangesentinel.motor.service.antifraude;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.api.orangesentinel.motor.dto.AvaliacaoPixDtos.AvaliacaoPixRequest;
import com.api.orangesentinel.motor.dto.AvaliacaoPixDtos.ContaPix;
import com.api.orangesentinel.motor.dto.AvaliacaoPixDtos.Recebimento;
import com.api.orangesentinel.motor.model.enums.Classificacao;
import com.api.orangesentinel.motor.model.enums.StatusConta;
import com.api.orangesentinel.motor.service.ParametrosRiscoService;
import com.api.orangesentinel.motor.service.antifraude.score.ConfiguracaoRisco;

/**
 * Checagem leve executada em cada Pix, sem montar o grafo global. Usa o último score calculado pela análise
 * completa (enviado pelo banco junto com a conta) e os recebimentos recentes da origem para detectar repasse
 * imediato.
 */
@Component
public class PixRiskGuard {

	/** Mínimo de remetentes distintos recentes para caracterizar funil em tempo real. */
	static final int MIN_REMETENTES_FUNIL = 3;

	/** Fração do valor do Pix que precisa ter acabado de chegar para caracterizar repasse imediato. */
	static final BigDecimal FRACAO_REPASSE = new BigDecimal("0.8");

	public enum Acao {

		APROVAR, APROVAR_COM_ALERTA, RETER, RECUSAR

	}

	/**
	 * @param contaAlertadaId conta que deve receber/atualizar alerta (null se nenhuma)
	 */
	public record Decisao(Acao acao, Long contaAlertadaId, Integer score, List<String> motivos) {

		static Decisao aprovar() {
			return new Decisao(Acao.APROVAR, null, null, List.of());
		}

	}

	private final ParametrosRiscoService parametrosService;

	public PixRiskGuard(ParametrosRiscoService parametrosService) {
		this.parametrosService = parametrosService;
	}

	public Decisao avaliar(AvaliacaoPixRequest req) {
		ContaPix origem = req.origem();
		ContaPix destino = req.destino();
		if (destino.status() == StatusConta.BLOQUEADA || destino.status() == StatusConta.ENCERRADA) {
			return new Decisao(Acao.RECUSAR, null, null,
					List.of("Conta de destino " + destino.status().name().toLowerCase() + " para recebimentos"));
		}
		if (origem.status() == StatusConta.SOB_ANALISE) {
			return new Decisao(Acao.RECUSAR, null, null,
					List.of("Conta de origem em análise antifraude: envios suspensos até a decisão do analista"));
		}
		if (destino.classificacaoRisco() == Classificacao.LARANJA || destino.status() == StatusConta.SOB_ANALISE) {
			return new Decisao(Acao.RETER, destino.id(), destino.scoreRisco(),
					List.of("Tempo real: Pix para conta sinalizada como possível laranja (score %s) foi retido"
						.formatted(destino.scoreRisco() == null ? "n/d" : destino.scoreRisco())));
		}

		ConfiguracaoRisco cfg = parametrosService.configuracao();
		Duration janela = cfg.limiteRepasseRapido();
		Instant corte = req.agora().minus(janela);
		List<Recebimento> recentes = req.recebimentosOrigem().stream().filter(r -> !r.em().isBefore(corte)).toList();
		long remetentes = recentes.stream().map(Recebimento::remetenteId).distinct().count();
		BigDecimal total = recentes.stream().map(Recebimento::valor).reduce(BigDecimal.ZERO, BigDecimal::add);
		if (remetentes >= MIN_REMETENTES_FUNIL && total.compareTo(req.valor().multiply(FRACAO_REPASSE)) >= 0) {
			return new Decisao(Acao.APROVAR_COM_ALERTA, origem.id(), null, List.of(String.format(Locale.ROOT,
					"Tempo real: recebeu R$ %.2f de %d contas nos últimos %d min e repassou R$ %.2f em seguida", total,
					remetentes, cfg.repasseRapidoMinutos(), req.valor())));
		}
		return Decisao.aprovar();
	}

}
