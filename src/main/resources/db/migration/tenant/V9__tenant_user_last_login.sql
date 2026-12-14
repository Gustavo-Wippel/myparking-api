-- O último acesso de cada pessoa a esta Empresa (análise 003, RN-16, ADR 0014; plano 003, T6.2).
--
-- A ADR 0014 dá ao Admin acesso a todas as Empresas e, em troca, transparência: "a Empresa vê quando o
-- Admin entrou e o que fez". O "o que fez" é o "quem fez" das Estadias (V8). O "quando" é esta coluna,
-- que o Gestor vê na lista da equipe. Vale para todos, não só para o Admin: o Gestor também enxerga
-- quando cada pessoa da equipe entrou por último.
--
-- Nula para quem ainda não entrou (o Convite pendente, por exemplo).
ALTER TABLE tenant_user ADD COLUMN last_login_at timestamptz;
