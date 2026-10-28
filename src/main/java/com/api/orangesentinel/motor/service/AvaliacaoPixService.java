package com.api.orangesentinel.motor.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.api.orangesentinel.motor.dto.AvaliacaoPixDtos.AvaliacaoPixRequest;
import com.api.orangesentinel.motor.dto.AvaliacaoPixDtos.AvaliacaoPixResponse;
import com.api.orangesentinel.motor.model.enums.OrigemAlerta;
import com.api.orangesentinel.motor.service.antifraude.PixRiskGuard;
import com.api.orangesentinel.motor.service.antifraude.PixRiskGuard.Decisao;

/**
 * Avalia um Pix em tempo real para o banco e, quando a decisão aponta uma conta suspeita, registra o alerta.
 */
@Service
public class AvaliacaoPixService {

	private static final Logger log = LoggerFactory.getLogger(AvaliacaoPixService.class);

	private final PixRiskGuard guard;

	private final AlertaService alertaService;

	public AvaliacaoPixService(PixRiskGuard guard, AlertaService alertaService) {
		this.guard = guard;
		this.alertaService = alertaService;
	}

	public AvaliacaoPixResponse avaliar(AvaliacaoPixRequest req) {
		Decisao decisao = guard.avaliar(req);
		if (decisao.contaAlertadaId() != null) {
			alertaService.registrar(decisao.contaAlertadaId(), OrigemAlerta.TEMPO_REAL, decisao.score(),
					decisao.motivos(), null);
			log.info("Alerta em tempo real para conta {}: {}", decisao.contaAlertadaId(),
					String.join("; ", decisao.motivos()));
		}
		return new AvaliacaoPixResponse(decisao.acao(), decisao.contaAlertadaId(), decisao.score(), decisao.motivos());
	}

}
