package com.api.orangesentinel.motor.service;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.api.orangesentinel.motor.client.BancoClient;
import com.api.orangesentinel.motor.client.BancoDtos.DecisaoFraude;
import com.api.orangesentinel.motor.exception.RecursoNaoEncontradoException;
import com.api.orangesentinel.motor.exception.RegraNegocioException;
import com.api.orangesentinel.motor.model.AlertaFraude;
import com.api.orangesentinel.motor.model.AnaliseRisco;
import com.api.orangesentinel.motor.model.enums.OrigemAlerta;
import com.api.orangesentinel.motor.model.enums.StatusAlerta;
import com.api.orangesentinel.motor.repository.AlertaFraudeRepository;

@Service
public class AlertaService {

	private final AlertaFraudeRepository repository;

	private final BancoClient bancoClient;

	public AlertaService(AlertaFraudeRepository repository, BancoClient bancoClient) {
		this.repository = repository;
		this.bancoClient = bancoClient;
	}

	/** Abre um alerta para a conta ou agrega a evidência ao alerta já aberto. */
	@Transactional
	public AlertaFraude registrar(Long contaId, OrigemAlerta origem, Integer score, List<String> motivos,
			AnaliseRisco analise) {
		AlertaFraude alerta = repository.findByContaIdAndStatus(contaId, StatusAlerta.ABERTO)
			.orElseGet(() -> repository.save(new AlertaFraude(contaId, origem)));
		alerta.registrarEvidencia(score, motivos, analise);
		return alerta;
	}

	@Transactional(readOnly = true)
	public Page<AlertaFraude> listar(StatusAlerta status, Pageable pageable) {
		return status == null ? repository.findAllBy(pageable) : repository.findByStatus(status, pageable);
	}

	@Transactional(readOnly = true)
	public List<AlertaFraude> daConta(Long contaId) {
		return repository.findByContaIdOrderByCriadoEmDesc(contaId);
	}

	/**
	 * Decisão do analista.
	 * <ul>
	 * <li>CONFIRMADO: o banco bloqueia a conta e estorna os Pix retidos às origens;</li>
	 * <li>FALSO_POSITIVO: o banco reativa a conta e credita normalmente os Pix retidos.</li>
	 * </ul>
	 * A movimentação financeira é do banco e acontece antes de o alerta ser marcado como resolvido; se o banco falhar,
	 * o alerta continua aberto e a decisão pode ser repetida.
	 */
	@Transactional
	public AlertaFraude resolver(Long alertaId, Long analistaId, String analistaNome, StatusAlerta decisao,
			String observacao) {
		if (decisao == StatusAlerta.ABERTO) {
			throw new RegraNegocioException("Decisão deve ser CONFIRMADO ou FALSO_POSITIVO");
		}
		AlertaFraude alerta = repository.findById(alertaId)
			.orElseThrow(() -> new RecursoNaoEncontradoException("Alerta", alertaId));
		if (alerta.getStatus() != StatusAlerta.ABERTO) {
			throw new RegraNegocioException("Alerta já resolvido");
		}
		bancoClient.decidirFraude(alerta.getContaId(), new DecisaoFraude(decisao, alertaId));
		alerta.resolver(decisao, analistaId, analistaNome, observacao);
		return alerta;
	}

}
