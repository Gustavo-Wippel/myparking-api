-- Quem fez o Check-in e o Checkout (análise 003, RF-12, RN-17; plano 003, T6.1).
--
-- Chaves estrangeiras para tenant_user, no MESMO banco: é o ganho de guardar o cadastro dos Usuários no
-- banco da Empresa (ADR 0013). O banco garante que a Estadia aponta para um cadastro que existe. E o
-- cadastro nunca é apagado (revogar o desliga, RN-19), então o nome continua na Estadia.
--
-- Nulas porque as Estadias de antes desta migration não sabem quem as fez. Toda Estadia nova grava o
-- check_in_by: a regra fica na entidade, que o exige.
ALTER TABLE stay
    ADD COLUMN check_in_by  uuid REFERENCES tenant_user (id),
    ADD COLUMN check_out_by uuid REFERENCES tenant_user (id),
    -- Quem fez o Checkout só existe se houve Checkout.
    ADD CONSTRAINT ck_stay_check_out_by CHECK (check_out_by IS NULL OR check_out_at IS NOT NULL);

-- Sem índice nas duas colunas, de propósito: nenhuma consulta busca Estadias por quem as fez, e o
-- índice só ajudaria a apagar um tenant_user, o que nunca acontece. Entra quando um relatório
-- "Estadias por Operador" pedir.
