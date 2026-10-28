package com.api.orangesentinel.motor.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;

import com.api.orangesentinel.motor.dto.AvaliacaoPixDtos.AvaliacaoPixRequest;
import com.api.orangesentinel.motor.dto.AvaliacaoPixDtos.AvaliacaoPixResponse;
import com.api.orangesentinel.motor.service.AvaliacaoPixService;

/**
 * API entre serviços usada pelo banco para avaliar cada Pix (protegida por {@code X-Internal-Key}).
 */
@Hidden
@RestController
@RequestMapping("/internal/avaliacoes")
public class InternalAvaliacaoController {

	private final AvaliacaoPixService service;

	public InternalAvaliacaoController(AvaliacaoPixService service) {
		this.service = service;
	}

	@PostMapping("/pix")
	public AvaliacaoPixResponse avaliarPix(@Valid @RequestBody AvaliacaoPixRequest req) {
		return service.avaliar(req);
	}

}
