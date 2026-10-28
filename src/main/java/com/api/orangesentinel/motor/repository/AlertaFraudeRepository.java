package com.api.orangesentinel.motor.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.api.orangesentinel.motor.model.AlertaFraude;
import com.api.orangesentinel.motor.model.enums.StatusAlerta;

public interface AlertaFraudeRepository extends JpaRepository<AlertaFraude, Long> {

	Optional<AlertaFraude> findByContaIdAndStatus(Long contaId, StatusAlerta status);

	Page<AlertaFraude> findByStatus(StatusAlerta status, Pageable pageable);

	Page<AlertaFraude> findAllBy(Pageable pageable);

	List<AlertaFraude> findByContaIdOrderByCriadoEmDesc(Long contaId);

}
