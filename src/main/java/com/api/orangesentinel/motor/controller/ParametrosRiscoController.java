package com.api.orangesentinel.motor.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.api.orangesentinel.motor.dto.ParametrosDtos.ParametrosRiscoRequest;
import com.api.orangesentinel.motor.dto.ParametrosDtos.ParametrosRiscoResponse;
import com.api.orangesentinel.motor.security.UsuarioLogado;
import com.api.orangesentinel.motor.service.ParametrosRiscoService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Parâmetros do modelo de risco. A leitura fica em {@code /api/fraude} (analista e admin, só consulta); a alteração
 * fica em {@code /api/admin} (somente admin). As regras de acesso por rota estão no {@code SecurityConfig}.
 */
@RestController
@Tag(name = "Parâmetros de risco")
public class ParametrosRiscoController {

	private final ParametrosRiscoService service;

	public ParametrosRiscoController(ParametrosRiscoService service) {
		this.service = service;
	}

	@GetMapping("/api/fraude/parametros-risco")
	@Operation(summary = "Consulta os parâmetros do modelo (analista e admin)")
	public ParametrosRiscoResponse consultar() {
		return ParametrosRiscoResponse.of(service.obter());
	}

	/** Mantido para compatibilidade com clientes que já usam a rota de admin. */
	@GetMapping("/api/admin/parametros-risco")
	@Operation(summary = "Consulta os parâmetros do modelo (admin)")
	public ParametrosRiscoResponse obter() {
		return ParametrosRiscoResponse.of(service.obter());
	}

	@PutMapping("/api/admin/parametros-risco")
	@Operation(summary = "Atualiza pesos, limiares e janelas do modelo (vale a partir da próxima análise)")
	public ParametrosRiscoResponse atualizar(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody ParametrosRiscoRequest req) {
		return ParametrosRiscoResponse.of(service.atualizar(req, UsuarioLogado.nome(jwt)));
	}

}
