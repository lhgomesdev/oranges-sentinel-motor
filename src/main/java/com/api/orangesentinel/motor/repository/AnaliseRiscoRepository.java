package com.api.orangesentinel.motor.repository;

import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.api.orangesentinel.motor.model.AnaliseRisco;

public interface AnaliseRiscoRepository extends JpaRepository<AnaliseRisco, Long> {

	List<AnaliseRisco> findByContaIdOrderByCriadaEmDesc(Long contaId, Pageable pageable);

}
