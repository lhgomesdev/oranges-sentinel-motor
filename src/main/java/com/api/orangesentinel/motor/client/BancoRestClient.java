package com.api.orangesentinel.motor.client;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.api.orangesentinel.motor.client.BancoDtos.ContaInfo;
import com.api.orangesentinel.motor.client.BancoDtos.ContaRisco;
import com.api.orangesentinel.motor.client.BancoDtos.ContaSimulada;
import com.api.orangesentinel.motor.client.BancoDtos.DecisaoFraude;
import com.api.orangesentinel.motor.client.BancoDtos.ResultadoDecisao;
import com.api.orangesentinel.motor.client.BancoDtos.TransacaoSimulada;
import com.api.orangesentinel.motor.dto.PageResponse;
import com.api.orangesentinel.motor.model.enums.Classificacao;
import com.api.orangesentinel.motor.service.antifraude.grafo.ArestaTransacao;
import com.api.orangesentinel.motor.service.antifraude.grafo.MovimentoExterno;

@Component
public class BancoRestClient implements BancoClient {

	private static final int TAMANHO_LOTE = 1000;

	private final RestClient client;

	public BancoRestClient(@Value("${app.banco.url}") String url, @Value("${app.internal.chave:}") String chave,
			@Value("${app.banco.timeout:PT90S}") Duration timeout) {
		this.client = ServicoHttp.criar(url, chave, timeout);
	}

	@Override
	public List<ContaInfo> contas(Collection<Long> ids) {
		List<Long> todos = new ArrayList<>(ids);
		List<ContaInfo> resultado = new ArrayList<>(todos.size());
		for (int i = 0; i < todos.size(); i += TAMANHO_LOTE) {
			List<Long> lote = todos.subList(i, Math.min(todos.size(), i + TAMANHO_LOTE));
			List<ContaInfo> parcial = client.post()
				.uri("/internal/contas/consulta")
				.body(Map.of("ids", lote))
				.retrieve()
				.body(new ParameterizedTypeReference<List<ContaInfo>>() {
				});
			if (parcial != null) {
				resultado.addAll(parcial);
			}
		}
		return resultado;
	}

	@Override
	public PageResponse<ContaInfo> ranking(Classificacao classificacao, int minScore, Pageable pageable) {
		return client.get().uri(uri -> {
			uri.path("/internal/contas/ranking")
				.queryParam("minScore", minScore)
				.queryParam("page", pageable.getPageNumber())
				.queryParam("size", pageable.getPageSize());
			if (classificacao != null) {
				uri.queryParam("classificacao", classificacao);
			}
			for (Sort.Order o : pageable.getSort()) {
				uri.queryParam("sort", o.getProperty() + "," + o.getDirection().name().toLowerCase());
			}
			return uri.build();
		}).retrieve().body(new ParameterizedTypeReference<PageResponse<ContaInfo>>() {
		});
	}

	@Override
	public List<ArestaTransacao> arestasPix(Instant desde) {
		return client.get()
			.uri(uri -> uri.path("/internal/transacoes/arestas").queryParam("desde", desde).build())
			.retrieve()
			.body(new ParameterizedTypeReference<List<ArestaTransacao>>() {
			});
	}

	@Override
	public List<MovimentoExterno> saques(Instant desde) {
		return client.get()
			.uri(uri -> uri.path("/internal/transacoes/saques").queryParam("desde", desde).build())
			.retrieve()
			.body(new ParameterizedTypeReference<List<MovimentoExterno>>() {
			});
	}

	@Override
	public void registrarRiscos(List<ContaRisco> riscos) {
		for (int i = 0; i < riscos.size(); i += TAMANHO_LOTE) {
			client.put()
				.uri("/internal/contas/riscos")
				.body(riscos.subList(i, Math.min(riscos.size(), i + TAMANHO_LOTE)))
				.retrieve()
				.toBodilessEntity();
		}
	}

	@Override
	public ResultadoDecisao decidirFraude(Long contaId, DecisaoFraude decisao) {
		return client.post()
			.uri("/internal/contas/{id}/decisao-fraude", contaId)
			.body(decisao)
			.retrieve()
			.body(ResultadoDecisao.class);
	}

	@Override
	public List<Long> criarContasSimuladas(List<ContaSimulada> contas) {
		List<Long> ids = new ArrayList<>(contas.size());
		for (int i = 0; i < contas.size(); i += TAMANHO_LOTE) {
			IdsResponse resp = client.post()
				.uri("/internal/simulacao/contas")
				.body(contas.subList(i, Math.min(contas.size(), i + TAMANHO_LOTE)))
				.retrieve()
				.body(IdsResponse.class);
			ids.addAll(resp.ids());
		}
		return ids;
	}

	@Override
	public void criarTransacoesSimuladas(List<TransacaoSimulada> transacoes) {
		for (int i = 0; i < transacoes.size(); i += TAMANHO_LOTE) {
			client.post()
				.uri("/internal/simulacao/transacoes")
				.body(transacoes.subList(i, Math.min(transacoes.size(), i + TAMANHO_LOTE)))
				.retrieve()
				.toBodilessEntity();
		}
	}

	@Override
	public int removerSimulados() {
		Map<String, Integer> resp = client.delete()
			.uri("/internal/simulacao")
			.retrieve()
			.body(new ParameterizedTypeReference<Map<String, Integer>>() {
			});
		return resp == null ? 0 : resp.getOrDefault("contasRemovidas", 0);
	}

	record IdsResponse(List<Long> ids) {
	}

}
