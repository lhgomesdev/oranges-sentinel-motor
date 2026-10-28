package com.api.orangesentinel.motor.integracao;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.data.domain.Pageable;
import org.springframework.web.client.ResourceAccessException;

import com.api.orangesentinel.motor.client.BancoClient;
import com.api.orangesentinel.motor.client.BancoDtos.ContaInfo;
import com.api.orangesentinel.motor.client.BancoDtos.ContaRisco;
import com.api.orangesentinel.motor.client.BancoDtos.ContaSimulada;
import com.api.orangesentinel.motor.client.BancoDtos.DecisaoFraude;
import com.api.orangesentinel.motor.client.BancoDtos.ResultadoDecisao;
import com.api.orangesentinel.motor.client.BancoDtos.TransacaoSimulada;
import com.api.orangesentinel.motor.dto.PageResponse;
import com.api.orangesentinel.motor.model.enums.Classificacao;
import com.api.orangesentinel.motor.model.enums.StatusAlerta;
import com.api.orangesentinel.motor.model.enums.StatusConta;
import com.api.orangesentinel.motor.model.enums.TipoTransacao;
import com.api.orangesentinel.motor.service.antifraude.grafo.ArestaTransacao;
import com.api.orangesentinel.motor.service.antifraude.grafo.MovimentoExterno;

/**
 * Banco em memória: guarda contas e transações simuladas e aplica o risco e as decisões que o motor envia, como o
 * serviço real faria.
 */
class FakeBanco implements BancoClient {

	private final AtomicLong proximoId = new AtomicLong(1000);

	final Map<Long, ContaInfo> contas = new LinkedHashMap<>();

	final List<TransacaoSimulada> transacoes = new ArrayList<>();

	final List<DecisaoFraude> decisoes = new ArrayList<>();

	boolean falharNaDecisao;

	void limpar() {
		contas.clear();
		transacoes.clear();
		decisoes.clear();
		falharNaDecisao = false;
	}

	@Override
	public synchronized List<ContaInfo> contas(Collection<Long> ids) {
		return ids.stream().map(contas::get).filter(c -> c != null).toList();
	}

	@Override
	public synchronized PageResponse<ContaInfo> ranking(Classificacao classificacao, int minScore, Pageable pageable) {
		List<ContaInfo> todas = contas.values()
			.stream()
			.filter(c -> c.scoreRisco() != null && c.scoreRisco() >= minScore)
			.filter(c -> classificacao == null || c.classificacaoRisco() == classificacao)
			.sorted(Comparator.comparing(ContaInfo::scoreRisco).reversed())
			.toList();
		int de = (int) Math.min(pageable.getOffset(), todas.size());
		int ate = Math.min(todas.size(), de + pageable.getPageSize());
		int paginas = (int) Math.ceil(todas.size() / (double) pageable.getPageSize());
		return new PageResponse<>(todas.subList(de, ate), pageable.getPageNumber(), pageable.getPageSize(),
				todas.size(), paginas);
	}

	@Override
	public synchronized List<ArestaTransacao> arestasPix(Instant desde) {
		List<ArestaTransacao> arestas = new ArrayList<>();
		for (int i = 0; i < transacoes.size(); i++) {
			TransacaoSimulada t = transacoes.get(i);
			if (t.tipo() == TipoTransacao.PIX && !t.timestamp().isBefore(desde)) {
				arestas.add(new ArestaTransacao((long) i, t.origemId(), t.destinoId(), t.valor(), t.timestamp()));
			}
		}
		return arestas;
	}

	@Override
	public synchronized List<MovimentoExterno> saques(Instant desde) {
		return transacoes.stream()
			.filter(t -> t.tipo() == TipoTransacao.SAQUE && !t.timestamp().isBefore(desde))
			.map(t -> new MovimentoExterno(t.origemId(), t.valor(), t.timestamp()))
			.toList();
	}

	@Override
	public synchronized void registrarRiscos(List<ContaRisco> riscos) {
		for (ContaRisco r : riscos) {
			ContaInfo c = contas.get(r.contaId());
			if (c == null) {
				continue;
			}
			StatusConta status = r.sobAnalise() && c.status() == StatusConta.ATIVA ? StatusConta.SOB_ANALISE : c.status();
			contas.put(c.id(), new ContaInfo(c.id(), c.usuarioId(), c.agencia(), c.numero(), c.titular(), status,
					r.score(), r.classificacao(), r.analisadoEm(), c.criadaEm()));
		}
	}

	@Override
	public synchronized ResultadoDecisao decidirFraude(Long contaId, DecisaoFraude decisao) {
		if (falharNaDecisao) {
			throw new ResourceAccessException("banco indisponível");
		}
		decisoes.add(decisao);
		ContaInfo c = contas.get(contaId);
		StatusConta status = decisao.decisao() == StatusAlerta.CONFIRMADO ? StatusConta.BLOQUEADA : StatusConta.ATIVA;
		contas.put(contaId, new ContaInfo(c.id(), c.usuarioId(), c.agencia(), c.numero(), c.titular(), status,
				c.scoreRisco(), c.classificacaoRisco(), c.analisadoEm(), c.criadaEm()));
		return new ResultadoDecisao(0, 0);
	}

	@Override
	public synchronized List<Long> criarContasSimuladas(List<ContaSimulada> novas) {
		List<Long> ids = new ArrayList<>();
		for (ContaSimulada c : novas) {
			long id = proximoId.incrementAndGet();
			contas.put(id, new ContaInfo(id, c.usuarioId(), "0001", String.valueOf(10_000_000 + id), c.titular(),
					StatusConta.ATIVA, null, null, null, c.criadaEm()));
			ids.add(id);
		}
		return ids;
	}

	@Override
	public synchronized void criarTransacoesSimuladas(List<TransacaoSimulada> novas) {
		transacoes.addAll(novas);
	}

	@Override
	public synchronized int removerSimulados() {
		int n = contas.size();
		contas.clear();
		transacoes.clear();
		return n;
	}

	ContaInfo conta(Long id) {
		return contas.get(id);
	}

	BigDecimal totalTransacionado() {
		return transacoes.stream().map(TransacaoSimulada::valor).reduce(BigDecimal.ZERO, BigDecimal::add);
	}

}
