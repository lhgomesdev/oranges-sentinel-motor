package com.api.orangesentinel.motor.service.antifraude;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.api.orangesentinel.motor.client.BancoClient;
import com.api.orangesentinel.motor.client.BancoDtos.ContaInfo;
import com.api.orangesentinel.motor.client.BancoDtos.ContaRisco;
import com.api.orangesentinel.motor.exception.ConflitoException;
import com.api.orangesentinel.motor.model.AnaliseRisco;
import com.api.orangesentinel.motor.model.ExecucaoAnalise;
import com.api.orangesentinel.motor.model.enums.Classificacao;
import com.api.orangesentinel.motor.model.enums.OrigemAlerta;
import com.api.orangesentinel.motor.repository.AnaliseRiscoRepository;
import com.api.orangesentinel.motor.repository.ExecucaoAnaliseRepository;
import com.api.orangesentinel.motor.service.AlertaService;
import com.api.orangesentinel.motor.service.ParametrosRiscoService;
import com.api.orangesentinel.motor.service.antifraude.grafo.ArestaTransacao;
import com.api.orangesentinel.motor.service.antifraude.grafo.Ciclo;
import com.api.orangesentinel.motor.service.antifraude.grafo.GrafoTransacoes;
import com.api.orangesentinel.motor.service.antifraude.grafo.GraphMetricsCalculator;
import com.api.orangesentinel.motor.service.antifraude.grafo.MetricasConta;
import com.api.orangesentinel.motor.service.antifraude.grafo.MovimentoExterno;
import com.api.orangesentinel.motor.service.antifraude.grafo.ResultadoGrafo;
import com.api.orangesentinel.motor.service.antifraude.score.ConfiguracaoRisco;
import com.api.orangesentinel.motor.service.antifraude.score.RiskScorer;
import com.api.orangesentinel.motor.service.antifraude.score.ScoreResultado;

/**
 * Análise completa da rede: busca as transações da janela no banco, monta o grafo em memória, calcula as métricas
 * de cada conta, aplica o modelo de risco e persiste os resultados. O risco calculado volta ao banco, que passa a
 * suspender as contas classificadas como LARANJA (e o motor abre um alerta para cada uma).
 */
@Service
public class AnaliseRiscoService {

	private static final Logger log = LoggerFactory.getLogger(AnaliseRiscoService.class);

	private final AtomicBoolean emExecucao = new AtomicBoolean(false);

	private volatile List<Ciclo> ultimosCiclos = List.of();

	private final BancoClient bancoClient;

	private final AnaliseRiscoRepository analiseRepository;

	private final ExecucaoAnaliseRepository execucaoRepository;

	private final ParametrosRiscoService parametrosService;

	private final AlertaService alertaService;

	private final RiskScorer scorer;

	private final TransactionTemplate tx;

	public AnaliseRiscoService(BancoClient bancoClient, AnaliseRiscoRepository analiseRepository,
			ExecucaoAnaliseRepository execucaoRepository, ParametrosRiscoService parametrosService,
			AlertaService alertaService, RiskScorer scorer, TransactionTemplate tx) {
		this.bancoClient = bancoClient;
		this.analiseRepository = analiseRepository;
		this.execucaoRepository = execucaoRepository;
		this.parametrosService = parametrosService;
		this.alertaService = alertaService;
		this.scorer = scorer;
		this.tx = tx;
	}

	public boolean isEmExecucao() {
		return emExecucao.get();
	}

	/** Ciclos encontrados na última execução (mantidos em memória). */
	public List<Ciclo> ultimosCiclos() {
		return ultimosCiclos;
	}

	public ExecucaoAnalise executar(String disparadaPor) {
		if (!emExecucao.compareAndSet(false, true)) {
			throw new ConflitoException("Já existe uma análise em execução");
		}
		try {
			return executarInterno(disparadaPor);
		}
		finally {
			emExecucao.set(false);
		}
	}

	private ExecucaoAnalise executarInterno(String disparadaPor) {
		Instant inicio = Instant.now();
		ConfiguracaoRisco config = parametrosService.configuracao();
		Instant desde = inicio.minus(config.janelaDias(), ChronoUnit.DAYS);

		// 1. Leitura no banco (fora da transação de escrita)
		List<ArestaTransacao> arestas = bancoClient.arestasPix(desde);
		List<MovimentoExterno> saques = bancoClient.saques(desde);
		GrafoTransacoes grafo = GrafoTransacoes.construir(arestas);
		Map<Long, Instant> criacao = criacaoDasContas(new ArrayList<>(grafo.contas()));

		// 2. Grafo + score em memória
		ResultadoGrafo resultado = GraphMetricsCalculator.calcular(grafo, saques, criacao, config, inicio);
		Map<Long, ScoreResultado> scores = new HashMap<>();
		resultado.metricas().forEach((conta, m) -> scores.put(conta, scorer.avaliar(m, config)));

		// 3. Persistência local e devolução do risco ao banco
		List<ContaRisco> riscos = new ArrayList<>();
		ExecucaoAnalise execucao = tx.execute(status -> persistir(inicio, desde, disparadaPor, resultado, scores, riscos));
		bancoClient.registrarRiscos(riscos);
		ultimosCiclos = resultado.ciclos();
		log.info("Análise #{} concluída: {} contas, {} arestas, {} ciclos, {} suspeitas, {} laranjas em {} ms",
				execucao.getId(), execucao.getNContas(), execucao.getNArestas(), execucao.getNCiclos(),
				execucao.getNSuspeitas(), execucao.getNLaranjas(), execucao.getDuracaoMs());
		return execucao;
	}

	private ExecucaoAnalise persistir(Instant inicio, Instant desde, String disparadaPor, ResultadoGrafo resultado,
			Map<Long, ScoreResultado> scores, List<ContaRisco> riscos) {
		ExecucaoAnalise execucao = execucaoRepository.save(new ExecucaoAnalise(inicio, desde, disparadaPor));
		Instant agora = Instant.now();
		int suspeitas = 0;
		int laranjas = 0;
		for (Map.Entry<Long, MetricasConta> e : resultado.metricas().entrySet()) {
			Long contaId = e.getKey();
			ScoreResultado s = scores.get(contaId);
			AnaliseRisco analise = analiseRepository.save(new AnaliseRisco(execucao, contaId, e.getValue(), s, agora));
			boolean laranja = s.classificacao() == Classificacao.LARANJA;
			riscos.add(new ContaRisco(contaId, s.score(), s.classificacao(), agora, laranja));
			if (s.classificacao() == Classificacao.SUSPEITA) {
				suspeitas++;
			}
			else if (laranja) {
				laranjas++;
				alertaService.registrar(contaId, OrigemAlerta.BATCH, s.score(), s.motivos(), analise);
			}
		}
		execucao.finalizar(Instant.now(), resultado.nVertices(), resultado.nArestas(), resultado.ciclos().size(),
				suspeitas, laranjas);
		return execucao;
	}

	private Map<Long, Instant> criacaoDasContas(List<Long> ids) {
		Map<Long, Instant> criacao = new HashMap<>();
		for (ContaInfo c : bancoClient.contas(ids)) {
			criacao.put(c.id(), c.criadaEm());
		}
		return criacao;
	}

}
