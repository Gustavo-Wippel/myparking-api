-- Capacidade da Unidade e Política de lotação (análise 005: RF-06 a RF-08, RN-01 a RN-07; ADR 0023;
-- plano 005, T3.1).

-- A Política de lotação: com a Unidade lotada, o Check-in é recusado (false, o padrão) ou passa
-- acima da Capacidade (true). Escolhida pelo Gestor no cadastro da Unidade.
ALTER TABLE unit ADD COLUMN over_capacity_allowed boolean NOT NULL DEFAULT false;

-- Uma linha por Unidade e por tipo de veículo: a Capacidade (configuração) e a Ocupação (estado vivo).
--
-- A Ocupação é um dado DERIVADO guardado: daria para contar as Estadias em aberto a cada Check-in,
-- mas a contagem não trava nada e duas contagens simultâneas veem o mesmo número (a corrida "conta,
-- depois grava"). Guardada numa linha, ela é travada com SELECT ... FOR UPDATE: um Check-in por vez
-- por Unidade e tipo, e a regra fica no domínio (ADR 0010, ADR 0023).
CREATE TABLE unit_capacity (
    unit_id      bigint      NOT NULL,
    vehicle_type varchar(10) NOT NULL,
    capacity     integer     NOT NULL,
    occupancy    integer     NOT NULL DEFAULT 0,

    -- Chave composta: a linha É o par (Unidade, tipo). O índice da chave também serve à chave
    -- estrangeira e às consultas por Unidade (unit_id é a primeira coluna).
    CONSTRAINT pk_unit_capacity PRIMARY KEY (unit_id, vehicle_type),
    CONSTRAINT fk_unit_capacity_unit FOREIGN KEY (unit_id) REFERENCES unit (id),

    -- Últimas linhas de defesa (ADR 0010): a API já garante as três. A Ocupação pode passar da
    -- Capacidade (Política "permitir"), por isso não há CHECK entre as duas.
    CONSTRAINT ck_unit_capacity_vehicle_type CHECK (vehicle_type IN ('CAR', 'MOTORCYCLE')),
    CONSTRAINT ck_unit_capacity_capacity CHECK (capacity BETWEEN 0 AND 9999),
    CONSTRAINT ck_unit_capacity_occupancy CHECK (occupancy >= 0)
);

-- Unidades que já existiam antes desta migration: Capacidade 0 (o Gestor configura depois) e a
-- Ocupação contada das Estadias em aberto, para começar coerente. Nas Empresas novas, não há linhas.
INSERT INTO unit_capacity (unit_id, vehicle_type, capacity, occupancy)
SELECT u.id, t.vehicle_type, 0,
       (SELECT count(*) FROM stay s
         WHERE s.unit_id = u.id AND s.vehicle_type = t.vehicle_type AND s.check_out_at IS NULL)
  FROM unit u
 CROSS JOIN (VALUES ('CAR'), ('MOTORCYCLE')) AS t (vehicle_type);
