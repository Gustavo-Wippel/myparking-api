-- Se o Vínculo é de Consultor (RN-02; plano 003, T5.1).
--
-- A RN-02 é uma regra ENTRE Empresas: só o Consultor tem Vínculo com mais de uma. Para conceder um
-- Vínculo de Consultor a quem já existe (RN-11), a API precisa saber se os Vínculos que ele já tem são de
-- Consultor. O Perfil mora no banco de cada Empresa (ADR 0013), e ler o banco de OUTRA Empresa dentro de
-- uma requisição quebraria o isolamento. O autenticador, que já guarda a existência do Vínculo, passa a
-- guardar também esta marca: só o necessário para a RN-02, não o Perfil.
--
-- Os Vínculos existentes são todos de Gestor (só o Admin cadastrava até aqui): false.
ALTER TABLE membership ADD COLUMN consultant boolean NOT NULL DEFAULT false;
