package com.api.orangesentinel.motor.integracao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

import com.api.orangesentinel.motor.client.AuthClient;
import com.api.orangesentinel.motor.client.BancoClient;
import com.api.orangesentinel.motor.client.BancoDtos.ContaInfo;
import com.api.orangesentinel.motor.model.enums.StatusConta;

/**
 * Sobe o motor completo contra um PostgreSQL real (Testcontainers; ignorado sem Docker), com banco e auth falsos em
 * memória e tokens assinados por uma chave de teste, como os que o serviço auth emitiria.
 */
@SpringBootTest(properties = { "app.internal.chave=chave-de-teste", "antifraude.agendamento-habilitado=false",
		"app.jwt.jwk-set-uri=http://localhost:1/jwks" })
@AutoConfigureMockMvc
@Import({ MotorIntegracaoTest.Infra.class })
@Testcontainers(disabledWithoutDocker = true)
class MotorIntegracaoTest {

	private static final long SEED = 42;

	private static final RSAKey CHAVE = chave();

	@Autowired
	MockMvc mvc;

	@Autowired
	FakeBanco banco;

	@TestConfiguration(proxyBeanMethods = false)
	static class Infra {

		@Bean
		@ServiceConnection
		PostgreSQLContainer postgres() {
			return new PostgreSQLContainer("postgres:17-alpine");
		}

		@Bean
		@Primary
		FakeBanco bancoFalso() {
			return new FakeBanco();
		}

		@Bean
		@Primary
		AuthClient authFalso() {
			return new FakeAuth();
		}

		@Bean
		@Primary
		JwtDecoder decoderDeTeste() throws Exception {
			return NimbusJwtDecoder.withPublicKey(CHAVE.toRSAPublicKey()).build();
		}

	}

	@BeforeEach
	@AfterEach
	void limpar() throws Exception {
		mvc.perform(autenticado(delete("/api/admin/simulacao"), token(1, "ADMIN", "Admin")));
		banco.limpar();
	}

	@Test
	void simulaDetectaLaranjasERepassaDecisaoAoBanco() throws Exception {
		String admin = token(1, "ADMIN", "Admin");
		String analista = token(2, "ANALISTA", "Ana Analista");

		mvc.perform(json(post("/api/admin/simulacao"), admin, """
				{"seed": %d, "clientesNormais": 80, "redesFunil": 2, "redesDispersao": 1, "cadeias": 1, "ciclos": 1}"""
			.formatted(SEED))).andExpect(status().isCreated()).andExpect(jsonPath("$.contasLaranja").isNumber());
		assertThat(banco.contas).isNotEmpty();
		assertThat(banco.transacoes).isNotEmpty();

		// Rede para a reprodução animada: só ADMIN; contas de fraude agrupadas por esquema, eventos em ordem
		mvc.perform(autenticado(get("/api/admin/simulacao/rede"), analista)).andExpect(status().isForbidden());
		String rede = mvc.perform(autenticado(get("/api/admin/simulacao/rede"), admin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.nos.length()").value(banco.contas.size()))
			.andExpect(jsonPath("$.nos[?(@.cenario == 'FUNIL' && @.rede == null)]").isEmpty())
			.andExpect(jsonPath("$.nos[?(@.cenario == 'CLIENTE_NORMAL' && @.rede != null)]").isEmpty())
			.andExpect(jsonPath("$.eventos[?(@.tipo == 'SAQUE' && @.destino == null)]").isNotEmpty())
			.andReturn()
			.getResponse()
			.getContentAsString();
		List<String> instantes = JsonPath.read(rede, "$.eventos[*].timestamp");
		assertThat(instantes).isNotEmpty().isSortedAccordingTo(java.util.Comparator.comparing(java.time.Instant::parse));
		assertThat(JsonPath.<List<Object>>read(rede, "$.nos[?(@.rede != null)].rede").stream().distinct())
			.hasSize(5);

		mvc.perform(autenticado(post("/api/fraude/analises"), analista))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.laranjas").value(org.hamcrest.Matchers.greaterThan(0)))
			.andExpect(jsonPath("$.ciclos").value(org.hamcrest.Matchers.greaterThan(0)));

		// O risco calculado voltou ao banco, que suspendeu as contas laranja
		assertThat(banco.contas.values()).anyMatch(c -> c.status() == StatusConta.SOB_ANALISE);

		String avaliacao = mvc.perform(autenticado(get("/api/admin/simulacao/avaliacao"), admin))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		assertThat(JsonPath.<Double>read(avaliacao, "$.laranja.recall")).isGreaterThanOrEqualTo(0.8);
		assertThat(JsonPath.<Double>read(avaliacao, "$.laranja.precisao")).isGreaterThanOrEqualTo(0.8);

		String ranking = mvc.perform(autenticado(get("/api/fraude/contas?classificacao=LARANJA"), analista))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		long laranjaId = JsonPath.<Number>read(ranking, "$.content[0].contaId").longValue();
		mvc.perform(autenticado(get("/api/fraude/contas/{id}", laranjaId), analista))
			.andExpect(jsonPath("$.conta.status").value("SOB_ANALISE"))
			.andExpect(jsonPath("$.ultimaAnalise.motivos").isNotEmpty());
		mvc.perform(autenticado(get("/api/fraude/contas/{id}/grafo", laranjaId), analista))
			.andExpect(jsonPath("$.nodes").isNotEmpty())
			.andExpect(jsonPath("$.edges").isNotEmpty());
		mvc.perform(autenticado(get("/api/fraude/ciclos"), analista)).andExpect(jsonPath("$").isNotEmpty());

		// Alerta aberto pela análise em lote; o analista confirma e o motor manda o banco bloquear e estornar
		String alertas = mvc.perform(autenticado(get("/api/fraude/alertas?status=ABERTO&size=200"), analista))
			.andReturn()
			.getResponse()
			.getContentAsString();
		List<Map<String, Object>> abertos = JsonPath.read(alertas, "$.content[?(@.contaId == %d)]".formatted(laranjaId));
		assertThat(abertos).hasSize(1);
		assertThat(abertos.getFirst()).containsEntry("origem", "BATCH");
		long alertaId = ((Number) abertos.getFirst().get("id")).longValue();
		mvc.perform(json(patch("/api/fraude/alertas/{id}", alertaId), analista, """
				{"decisao": "CONFIRMADO", "observacao": "Conta laranja confirmada"}"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CONFIRMADO"))
			.andExpect(jsonPath("$.analista").value("Ana Analista"));
		assertThat(banco.decisoes).hasSize(1);
		assertThat(banco.conta(laranjaId).status()).isEqualTo(StatusConta.BLOQUEADA);

		// Alerta já resolvido não pode ser decidido de novo
		mvc.perform(json(patch("/api/fraude/alertas/{id}", alertaId), analista, """
				{"decisao": "FALSO_POSITIVO"}""")).andExpect(status().isUnprocessableContent());
	}

	@Test
	void alertaContinuaAbertoSeOBancoFalharNaDecisao() throws Exception {
		String analista = token(2, "ANALISTA", "Ana Analista");
		ContaInfo suspeita = contaDe(7L, StatusConta.ATIVA);
		banco.contas.put(7L, suspeita);
		mvc.perform(json(post("/internal/avaliacoes/pix").header("X-Internal-Key", "chave-de-teste"), null, pixParaLaranja()))
			.andExpect(status().isOk());

		String alertas = mvc.perform(autenticado(get("/api/fraude/alertas?status=ABERTO"), analista))
			.andReturn()
			.getResponse()
			.getContentAsString();
		long alertaId = JsonPath.<Number>read(alertas, "$.content[0].id").longValue();

		banco.falharNaDecisao = true;
		mvc.perform(json(patch("/api/fraude/alertas/{id}", alertaId), analista, """
				{"decisao": "CONFIRMADO"}""")).andExpect(status().isBadGateway());
		mvc.perform(autenticado(get("/api/fraude/alertas?status=ABERTO"), analista))
			.andExpect(jsonPath("$.content[0].status").value("ABERTO"));
	}

	@Test
	void avaliacaoDePixEmTempoRealRetemParaLaranjaERecusaBloqueada() throws Exception {
		String interno = "chave-de-teste";
		mvc.perform(json(post("/internal/avaliacoes/pix").header("X-Internal-Key", interno), null, pixParaLaranja()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.acao").value("RETER"))
			.andExpect(jsonPath("$.contaAlertadaId").value(7));

		String pixBloqueado = """
				{"origem": {"id": 1, "status": "ATIVA"}, "destino": {"id": 7, "status": "BLOQUEADA"},
				 "valor": 50.00, "agora": "%s"}""".formatted(Instant.now());
		mvc.perform(json(post("/internal/avaliacoes/pix").header("X-Internal-Key", interno), null, pixBloqueado))
			.andExpect(jsonPath("$.acao").value("RECUSAR"));

		// Funil em tempo real: a origem acabou de receber de 3 contas e repassa quase tudo
		Instant agora = Instant.now();
		String repasse = """
				{"origem": {"id": 1, "status": "ATIVA"}, "destino": {"id": 9, "status": "ATIVA"},
				 "valor": 900.00, "agora": "%s",
				 "recebimentosOrigem": [
					 {"remetenteId": 11, "valor": 300.00, "em": "%s"},
					 {"remetenteId": 12, "valor": 300.00, "em": "%s"},
					 {"remetenteId": 13, "valor": 300.00, "em": "%s"}]}"""
			.formatted(agora, agora.minusSeconds(120), agora.minusSeconds(90), agora.minusSeconds(60));
		mvc.perform(json(post("/internal/avaliacoes/pix").header("X-Internal-Key", interno), null, repasse))
			.andExpect(jsonPath("$.acao").value("APROVAR_COM_ALERTA"))
			.andExpect(jsonPath("$.contaAlertadaId").value(1));

		// Recebimentos antigos (fora da janela de repasse rápido) não contam
		String antigo = repasse.replace(agora.minusSeconds(120).toString(), agora.minusSeconds(7200).toString());
		mvc.perform(json(post("/internal/avaliacoes/pix").header("X-Internal-Key", interno), null, antigo))
			.andExpect(jsonPath("$.acao").value("APROVAR"));
	}

	@Test
	void permissoesEChaveInterna() throws Exception {
		mvc.perform(get("/api/fraude/contas")).andExpect(status().isUnauthorized());
		mvc.perform(autenticado(get("/api/fraude/contas"), token(3, "CLIENTE", "Cliente"))).andExpect(status().isForbidden());
		mvc.perform(autenticado(get("/api/admin/parametros-risco"), token(2, "ANALISTA", "Ana")))
			.andExpect(status().isForbidden());
		mvc.perform(autenticado(get("/api/admin/parametros-risco"), token(1, "ADMIN", "Admin")))
			.andExpect(status().isOk());
		mvc.perform(json(post("/internal/avaliacoes/pix"), null, pixParaLaranja())).andExpect(status().isForbidden());
		mvc.perform(json(post("/internal/avaliacoes/pix").header("X-Internal-Key", "errada"), null, pixParaLaranja()))
			.andExpect(status().isForbidden());
	}

	@Test
	void analistaConsultaParametrosMasSoAdminAltera() throws Exception {
		String analista = token(2, "ANALISTA", "Ana");
		String admin = token(1, "ADMIN", "Admin Teste");
		String atuais = mvc.perform(autenticado(get("/api/fraude/parametros-risco"), analista))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.limiarLaranja").isNumber())
			.andReturn()
			.getResponse()
			.getContentAsString();
		mvc.perform(autenticado(get("/api/fraude/parametros-risco"), token(3, "CLIENTE", "Cliente")))
			.andExpect(status().isForbidden());
		mvc.perform(json(put("/api/admin/parametros-risco"), analista, atuais)).andExpect(status().isForbidden());

		// A alteração registra quem a fez, e o analista passa a ver o autor
		mvc.perform(json(put("/api/admin/parametros-risco"), admin, atuais))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.atualizadoPor").value("Admin Teste"));
		mvc.perform(autenticado(get("/api/fraude/parametros-risco"), analista))
			.andExpect(jsonPath("$.atualizadoPor").value("Admin Teste"));
	}

	@Test
	void simulacaoDuplicadaEhRejeitada() throws Exception {
		String admin = token(1, "ADMIN", "Admin");
		String body = """
				{"seed": 1, "clientesNormais": 10, "redesFunil": 0, "redesDispersao": 0, "cadeias": 0, "ciclos": 0}""";
		mvc.perform(json(post("/api/admin/simulacao"), admin, body)).andExpect(status().isCreated());
		mvc.perform(json(post("/api/admin/simulacao"), admin, body)).andExpect(status().isConflict());
	}

	// ------------------------------------------------------------------ helpers

	private static String pixParaLaranja() {
		return """
				{"origem": {"id": 1, "status": "ATIVA"},
				 "destino": {"id": 7, "status": "ATIVA", "scoreRisco": 91, "classificacaoRisco": "LARANJA"},
				 "valor": 200.00, "agora": "%s"}""".formatted(Instant.now());
	}

	private static ContaInfo contaDe(Long id, StatusConta status) {
		return new ContaInfo(id, id, "0001", "1000000" + id, "Titular " + id, status, 91,
				com.api.orangesentinel.motor.model.enums.Classificacao.LARANJA, Instant.now(), Instant.now());
	}

	private static RSAKey chave() {
		try {
			return new RSAKeyGenerator(2048).keyID("teste").generate();
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** Token no formato do serviço auth (RS256, claims sub/nome/roles/iss). */
	private static String token(long usuarioId, String role, String nome) {
		Instant agora = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.issuer("orangesentinel-auth")
			.subject(String.valueOf(usuarioId))
			.issuedAt(agora)
			.expiresAt(agora.plusSeconds(600))
			.claim("nome", nome)
			.claim("roles", List.of(role))
			.build();
		JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(CHAVE.getKeyID()).build();
		return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(CHAVE)))
			.encode(JwtEncoderParameters.from(header, claims))
			.getTokenValue();
	}

	private static MockHttpServletRequestBuilder autenticado(MockHttpServletRequestBuilder req, String token) {
		return req.header("Authorization", "Bearer " + token);
	}

	private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder req, String token, String body) {
		MockHttpServletRequestBuilder r = token == null ? req : autenticado(req, token);
		return r.contentType(MediaType.APPLICATION_JSON).content(body);
	}

}
