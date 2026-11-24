-- Esquema de fraude a que cada conta simulada pertence (agrupa as redes na visualização do simulador)
ALTER TABLE rotulo_simulacao ADD COLUMN rede INTEGER;
