package com.api.orangesentinel.motor.client;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Pageable;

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

/**
 * Acesso do motor aos dados do serviço banco (contas e transações), que ele não possui.
 */
public interface BancoClient {

	/** Contas pelos ids (as que não existirem simplesmente não voltam). */
	List<ContaInfo> contas(Collection<Long> ids);

	PageResponse<ContaInfo> ranking(Classificacao classificacao, int minScore, Pageable pageable);

	/** Pix concluídos desde o instante informado (arestas do grafo). */
	List<ArestaTransacao> arestasPix(Instant desde);

	List<MovimentoExterno> saques(Instant desde);

	/** Grava o risco calculado nas contas e suspende as marcadas como {@code sobAnalise}. */
	void registrarRiscos(List<ContaRisco> riscos);

	/** Bloqueia a conta e estorna os Pix retidos (CONFIRMADO) ou a reativa e libera os valores (FALSO_POSITIVO). */
	ResultadoDecisao decidirFraude(Long contaId, DecisaoFraude decisao);

	/** Cria contas simuladas e devolve os ids na mesma ordem. */
	List<Long> criarContasSimuladas(List<ContaSimulada> contas);

	void criarTransacoesSimuladas(List<TransacaoSimulada> transacoes);

	/** Remove contas, chaves e transações simuladas; devolve quantas contas foram removidas. */
	int removerSimulados();

}
