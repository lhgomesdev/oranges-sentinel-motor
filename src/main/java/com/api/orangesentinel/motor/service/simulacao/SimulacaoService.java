package com.api.orangesentinel.motor.service.simulacao;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.Map;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.api.orangesentinel.motor.client.AuthClient;
import com.api.orangesentinel.motor.client.AuthClient.UsuarioSimulado;
import com.api.orangesentinel.motor.client.BancoClient;
import com.api.orangesentinel.motor.client.BancoDtos.ContaInfo;
import com.api.orangesentinel.motor.client.BancoDtos.ContaSimulada;
import com.api.orangesentinel.motor.client.BancoDtos.TransacaoSimulada;
import com.api.orangesentinel.motor.dto.SimulacaoDtos.AvaliacaoResponse;
import com.api.orangesentinel.motor.dto.SimulacaoDtos.EventoRede;
import com.api.orangesentinel.motor.dto.SimulacaoDtos.NoRede;
import com.api.orangesentinel.motor.dto.SimulacaoDtos.RedeSimulacaoResponse;
import com.api.orangesentinel.motor.dto.SimulacaoDtos.SimulacaoRequest;
import com.api.orangesentinel.motor.dto.SimulacaoDtos.SimulacaoResponse;
import com.api.orangesentinel.motor.exception.ConflitoException;
import com.api.orangesentinel.motor.model.RotuloSimulacao;
import com.api.orangesentinel.motor.repository.RotuloSimulacaoRepository;
import com.api.orangesentinel.motor.repository.SimulacaoMotorRepository;
import com.api.orangesentinel.motor.service.simulacao.AvaliacaoCalculator.Amostra;
import com.api.orangesentinel.motor.service.simulacao.GeradorSimulacao.ContaSim;
import com.api.orangesentinel.motor.service.simulacao.GeradorSimulacao.DadosSimulados;
import com.api.orangesentinel.motor.service.simulacao.GeradorSimulacao.TxSim;

/**
 * Orquestra o simulador entre os três serviços: gera os dados, cria os clientes no auth, as contas e transações no
 * banco e guarda aqui os rótulos verdadeiros para avaliar o motor.
 */
@Service
public class SimulacaoService {

	private static final Logger log = LoggerFactory.getLogger(SimulacaoService.class);

	/** Senha de todos os usuários simulados (permite logar como um deles para explorar o banco). */
	public static final String SENHA_SIMULADOS = "simulado123";

	/** Maior histórico que o simulador gera (limite de {@code dias} na requisição). */
	private static final int HISTORICO_MAXIMO_DIAS = 90;

	private final SimulacaoMotorRepository repository;

	private final RotuloSimulacaoRepository rotuloRepository;

	private final AuthClient authClient;

	private final BancoClient bancoClient;

	public SimulacaoService(SimulacaoMotorRepository repository, RotuloSimulacaoRepository rotuloRepository,
			AuthClient authClient, BancoClient bancoClient) {
		this.repository = repository;
		this.rotuloRepository = rotuloRepository;
		this.authClient = authClient;
		this.bancoClient = bancoClient;
	}

	/**
	 * Não é transacional: envolve chamadas a outros serviços. Se algo falhar no meio, remove o que já foi criado para
	 * não deixar dados pela metade.
	 */
	public SimulacaoResponse gerar(SimulacaoRequest req) {
		if (rotuloRepository.count() > 0) {
			throw new ConflitoException(
					"Já existem dados simulados. Remova-os com DELETE /api/admin/simulacao antes de gerar novamente.");
		}
		DadosSimulados dados = GeradorSimulacao.gerar(new GeradorSimulacao.Parametros(req.seed(), req.clientesNormais(),
				req.redesFunil(), req.redesDispersao(), req.cadeias(), req.ciclos(), req.dias()), Instant.now());
		try {
			return persistir(req, dados);
		}
		catch (RuntimeException e) {
			log.error("Falha ao gerar a simulação; removendo o que já havia sido criado", e);
			try {
				limpar();
			}
			catch (RuntimeException limpeza) {
				log.error("Falha ao desfazer a simulação parcial", limpeza);
			}
			throw e;
		}
	}

	private SimulacaoResponse persistir(SimulacaoRequest req, DadosSimulados dados) {
		int n = dados.contas().size();
		Random rndCpf = new Random(req.seed() ^ 0x5EEDL);
		Set<String> cpfs = new HashSet<>();
		List<UsuarioSimulado> usuarios = new ArrayList<>(n);
		for (ContaSim c : dados.contas()) {
			String email = "sim%d.%d@orangesentinel.sim".formatted(c.idx(), req.seed());
			usuarios.add(new UsuarioSimulado(c.nome(), cpfUnico(rndCpf, cpfs), email, c.criadaEm()));
		}
		List<Long> usuarioIds = authClient.criarSimulados(SENHA_SIMULADOS, usuarios);

		List<ContaSimulada> contas = new ArrayList<>(n);
		for (ContaSim c : dados.contas()) {
			int i = c.idx();
			contas.add(new ContaSimulada(usuarioIds.get(i), c.nome(), dados.saldos().getOrDefault(i, BigDecimal.ZERO),
					c.criadaEm(), usuarios.get(i).email()));
		}
		List<Long> contaIds = bancoClient.criarContasSimuladas(contas);

		List<TransacaoSimulada> transacoes = new ArrayList<>(dados.transacoes().size());
		for (TxSim t : dados.transacoes()) {
			transacoes.add(new TransacaoSimulada(t.origem() == null ? null : contaIds.get(t.origem()),
					t.destino() == null ? null : contaIds.get(t.destino()), t.valor(), t.tipo(), t.descricao(), t.timestamp()));
		}
		bancoClient.criarTransacoesSimuladas(transacoes);

		List<Object[]> rotulos = new ArrayList<>(n);
		for (ContaSim c : dados.contas()) {
			rotulos.add(new Object[] { contaIds.get(c.idx()), c.cenario().isLaranja(), c.cenario().name(), c.rede() });
		}
		repository.inserirRotulos(rotulos);

		int laranjas = (int) dados.contas().stream().filter(c -> c.cenario().isLaranja()).count();
		log.info("Simulação seed={} gerada: {} contas ({} laranjas), {} transações", req.seed(), n, laranjas,
				transacoes.size());
		return new SimulacaoResponse(req.seed(), n, n, transacoes.size(), laranjas, SENHA_SIMULADOS);
	}

	/** Remove os dados simulados dos três serviços; devolve quantos usuários foram removidos. */
	public int limpar() {
		repository.limpar();
		bancoClient.removerSimulados();
		return authClient.removerSimulados();
	}

	/** Rótulo verdadeiro × classificação atual de cada conta simulada (lida no banco). */
	@Transactional(readOnly = true)
	public AvaliacaoResponse avaliar() {
		List<RotuloSimulacao> rotulos = rotuloRepository.findAll();
		var contas = bancoClient.contas(rotulos.stream().map(RotuloSimulacao::getContaId).toList())
			.stream()
			.collect(java.util.stream.Collectors.toMap(ContaInfo::id, java.util.function.Function.identity()));
		List<Amostra> amostras = new ArrayList<>(rotulos.size());
		for (RotuloSimulacao r : rotulos) {
			ContaInfo c = contas.get(r.getContaId());
			amostras.add(new Amostra(r.getContaId(), r.getCenario(), r.isEhLaranja(), c == null ? null : c.scoreRisco(),
					c == null ? null : c.classificacaoRisco()));
		}
		return AvaliacaoCalculator.avaliar(amostras);
	}

	/**
	 * Contas simuladas e seus movimentos (Pix entre elas e saques), em ordem cronológica. Pix envolvendo contas reais
	 * ficam de fora: a visualização mostra só a rede gerada. Busca desde o maior histórico que o simulador aceita.
	 */
	@Transactional(readOnly = true)
	public RedeSimulacaoResponse rede() {
		List<RotuloSimulacao> rotulos = rotuloRepository.findAll();
		Map<Long, ContaInfo> contas = bancoClient.contas(rotulos.stream().map(RotuloSimulacao::getContaId).toList())
			.stream()
			.collect(java.util.stream.Collectors.toMap(ContaInfo::id, java.util.function.Function.identity()));
		List<NoRede> nos = rotulos.stream()
			.filter(r -> contas.containsKey(r.getContaId()))
			.map(r -> {
				ContaInfo c = contas.get(r.getContaId());
				return new NoRede(r.getContaId(), c.titular(), r.getCenario(), r.isEhLaranja(), r.getRede(), c.status(),
						c.scoreRisco(), c.classificacaoRisco());
			})
			.toList();

		Instant desde = Instant.now().minus(HISTORICO_MAXIMO_DIAS + 1, ChronoUnit.DAYS);
		List<EventoRede> eventos = new ArrayList<>();
		bancoClient.arestasPix(desde)
			.stream()
			.filter(a -> contas.containsKey(a.origem()) && contas.containsKey(a.destino()))
			.forEach(a -> eventos.add(new EventoRede("PIX", a.origem(), a.destino(), a.valor(), a.timestamp())));
		bancoClient.saques(desde)
			.stream()
			.filter(m -> contas.containsKey(m.contaId()))
			.forEach(m -> eventos.add(new EventoRede("SAQUE", m.contaId(), null, m.valor(), m.timestamp())));
		eventos.sort(Comparator.comparing(EventoRede::timestamp));

		Instant inicio = eventos.isEmpty() ? null : eventos.getFirst().timestamp();
		Instant fim = eventos.isEmpty() ? null : eventos.getLast().timestamp();
		return new RedeSimulacaoResponse(inicio, fim, nos, eventos);
	}

	/**
	 * CPF fictício começando com 9, único dentro da simulação. Colisão com um CPF já cadastrado é improvável (1 em
	 * 10¹⁰) e, se ocorrer, a restrição UNIQUE do auth recusa a geração inteira.
	 */
	private static String cpfUnico(Random rnd, Set<String> usados) {
		String cpf;
		do {
			cpf = "9" + String.format("%010d", rnd.nextLong(10_000_000_000L));
		}
		while (!usados.add(cpf));
		return cpf;
	}

}
