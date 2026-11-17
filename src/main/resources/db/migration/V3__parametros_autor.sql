-- Quem fez a última alteração dos parâmetros (exibido para analistas e admins)
ALTER TABLE parametros_risco ADD COLUMN atualizado_por VARCHAR(120);
