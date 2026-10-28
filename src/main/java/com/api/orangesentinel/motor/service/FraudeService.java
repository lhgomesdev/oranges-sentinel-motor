package com.api.orangesentinel.motor.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.api.orangesentinel.motor.client.BancoClient;
import com.api.orangesentinel.motor.client.BancoDtos.ContaInfo;
import com.api.orangesentinel.motor.config.AntifraudeProperties;
import com.api.orangesentinel.motor.dto.FraudeDtos.AlertaResponse;
import com.api.orangesentinel.motor.dto.FraudeDtos.AnaliseResponse;
import com.api.orangesentinel.motor.dto.FraudeDtos.ArestaGrafo;
import com.api.orangesentinel.motor.dto.FraudeDtos.CicloResponse;
import com.api.orangesentinel.motor.dto.FraudeDtos.ContaCiclo;
import com.api.orangesentinel.motor.dto.FraudeDtos.ContaRiscoDetalhe;
import com.api.orangesentinel.motor.dto.FraudeDtos.ContaRiscoResponse;
import com.api.orangesentinel.motor.dto.FraudeDtos.ExecucaoResponse;
import com.api.orangesentinel.motor.dto.FraudeDtos.GrafoResponse;
import com.api.orangesentinel.motor.dto.FraudeDtos.NoGrafo;
import com.api.orangesentinel.motor.dto.FraudeDtos.PontoHistorico;
import com.api.orangesentinel.motor.dto.PageResponse;
import com.api.orangesentinel.motor.exception.RecursoNaoEncontradoException;
import com.api.orangesentinel.motor.model.AlertaFraude;
import com.api.orangesentinel.motor.model.AnaliseRisco;
import com.api.orangesentinel.motor.model.enums.Classificacao;
import com.api.orangesentinel.motor.model.enums.StatusAlerta;
import com.api.orangesentinel.motor.repository.AnaliseRiscoRepository;
import com.api.orangesentinel.motor.repository.ExecucaoAnaliseRepository;
import com.api.orangesentinel.motor.service.antifraude.AnaliseRiscoService;
import com.api.orangesentinel.motor.service.antifraude.grafo.Ciclo;
import com.api.orangesentinel.motor.service.antifraude.grafo.GrafoTransacoes;
import com.api.orangesentinel.motor.service.antifraude.grafo.GrafoTransacoes.SubgrafoEgo;

/**
 * Consultas da área do analista antifraude (ranking de risco, detalhe da conta, grafo, ciclos e alertas). Os dados
 * cadastrais das contas (número, titular, status) vêm do serviço banco.
 */
@Service
public class FraudeService {

	private static final int TAMANHO_HISTORICO = 30;

	private final BancoClient bancoClient;

	private final AnaliseRiscoRepository analiseRepository;

	private final ExecucaoAnaliseRepository execucaoRepository;

	private final AlertaService alertaService;

	private final AnaliseRiscoService analiseRiscoService;

	private final ParametrosRiscoService parametrosService;

	private final AntifraudeProperties properties;

	public FraudeService(BancoClient bancoClient, AnaliseRiscoRepository analiseRepository,
			ExecucaoAnaliseRepository execucaoRepository, AlertaService alertaService,
			AnaliseRiscoService analiseRiscoService, ParametrosRiscoService parametrosService,
			AntifraudeProperties properties) {
		this.bancoClient = bancoClient;
		this.analiseRepository = analiseRepository;
		this.execucaoRepository = execucaoRepository;
		this.alertaService = alertaService;
		this.analiseRiscoService = analiseRiscoService;
		this.parametrosService = parametrosService;
		this.properties = properties;
	}

	public PageResponse<ContaRiscoResponse> ranking(Classificacao classificacao, int minScore, Pageable pageable) {
		PageResponse<ContaInfo> pagina = bancoClient.ranking(classificacao, minScore, pageable);
		return new PageResponse<>(pagina.content().stream().map(ContaRiscoResponse::of).toList(), pagina.page(),
				pagina.size(), pagina.totalElements(), pagina.totalPages());
	}

	@Transactional(readOnly = true)
	public ContaRiscoDetalhe detalhe(Long contaId) {
		ContaInfo conta = bancoClient.contas(List.of(contaId))
			.stream()
			.findFirst()
			.orElseThrow(() -> new RecursoNaoEncontradoException("Conta", contaId));
		List<AnaliseRisco> analises = analiseRepository.findByContaIdOrderByCriadaEmDesc(contaId,
				PageRequest.of(0, TAMANHO_HISTORICO));
		AnaliseResponse ultima = analises.isEmpty() ? null : AnaliseResponse.of(analises.getFirst());
		List<PontoHistorico> historico = analises.reversed()
			.stream()
			.map(a -> new PontoHistorico(a.getCriadaEm(), a.getScore(), a.getClassificacao()))
			.toList();
		List<AlertaResponse> alertas = alertaService.daConta(contaId)
			.stream()
			.map(a -> AlertaResponse.of(a, conta))
			.toList();
		return new ContaRiscoDetalhe(ContaRiscoResponse.of(conta), ultima, historico, alertas);
	}

	/** Subgrafo ao redor da conta (vizinhos até {@code profundidade} saltos) na janela de análise. */
	public GrafoResponse grafo(Long contaId, int profundidade) {
		if (bancoClient.contas(List.of(contaId)).isEmpty()) {
			throw new RecursoNaoEncontradoException("Conta", contaId);
		}
		int prof = Math.clamp(profundidade, 1, 4);
		Instant desde = Instant.now().minus(parametrosService.configuracao().janelaDias(), ChronoUnit.DAYS);
		GrafoTransacoes grafo = GrafoTransacoes.construir(bancoClient.arestasPix(desde));
		SubgrafoEgo ego = grafo.ego(contaId, prof, properties.grafoMaxNosEgo());
		Map<Long, ContaInfo> contas = indexar(bancoClient.contas(ego.contas()));
		List<NoGrafo> nos = ego.contas()
			.stream()
			.filter(contas::containsKey)
			.map(id -> {
				ContaInfo c = contas.get(id);
				return new NoGrafo(id, c.numero(), c.titular(), c.status(), c.scoreRisco(), c.classificacaoRisco(),
						id.equals(contaId));
			})
			.toList();
		List<ArestaGrafo> arestas = ego.arestas()
			.stream()
			.map(a -> new ArestaGrafo(a.transacaoId(), a.origem(), a.destino(), a.valor(), a.timestamp()))
			.toList();
		return new GrafoResponse(contaId, prof, desde, nos, arestas);
	}

	public List<CicloResponse> ciclos() {
		List<Ciclo> ciclos = analiseRiscoService.ultimosCiclos();
		Map<Long, ContaInfo> contas = indexar(
				bancoClient.contas(ciclos.stream().flatMap(c -> c.contas().stream()).distinct().toList()));
		return ciclos.stream()
			.map(c -> new CicloResponse(c.comprimento(), c.contas().stream().map(id -> {
				ContaInfo conta = contas.get(id);
				return conta == null ? new ContaCiclo(id, null, null, null)
						: new ContaCiclo(id, conta.numero(), conta.titular(), conta.scoreRisco());
			}).toList(), c.valorCirculado(), c.inicio(), c.fim()))
			.toList();
	}

	@Transactional(readOnly = true)
	public Page<ExecucaoResponse> execucoes(Pageable pageable) {
		return execucaoRepository.findAll(pageable).map(ExecucaoResponse::of);
	}

	@Transactional(readOnly = true)
	public Page<AlertaResponse> alertas(StatusAlerta status, Pageable pageable) {
		Page<AlertaFraude> pagina = alertaService.listar(status, pageable);
		Map<Long, ContaInfo> contas = indexar(
				bancoClient.contas(pagina.getContent().stream().map(AlertaFraude::getContaId).distinct().toList()));
		return pagina.map(a -> AlertaResponse.of(a, contas.get(a.getContaId())));
	}

	public AlertaResponse resolverAlerta(Long alertaId, Long analistaId, String analistaNome, StatusAlerta decisao,
			String observacao) {
		AlertaFraude alerta = alertaService.resolver(alertaId, analistaId, analistaNome, decisao, observacao);
		return AlertaResponse.of(alerta, bancoClient.contas(List.of(alerta.getContaId())).stream().findFirst().orElse(null));
	}

	private static Map<Long, ContaInfo> indexar(List<ContaInfo> contas) {
		return contas.stream().collect(Collectors.toMap(ContaInfo::id, Function.identity()));
	}

}
