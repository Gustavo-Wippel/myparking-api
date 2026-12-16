# MyParking API: projeto de aprendizagem (PDI Backend)

Este projeto faz parte do PDI (Plano de Desenvolvimento Individual) de backend do Gustavo.
**O objetivo principal é o aprendizado, não a velocidade de entrega.**

## Objetivos do PDI
- Arquitetura: desenho da solução e arquitetura multi-tenant.
- Segurança: autenticação, JWT e isolamento entre tenants.
- Regras de negócio: modelagem e implementação do domínio de estacionamento.
- Logs e observabilidade (em nível básico).

## Fluxo de trabalho
Cada feature ou épico passa por um ciclo com skills próprias:

1. `/analisar <feature>`: análise técnica → `docs/analises/NNN-<slug>.md`
2. `/revisar-analise <NNN>`: revisão crítica, decisões fechadas → ADRs em `docs/decisoes/NNNN-<slug>.md` (formato MADR)
3. `/planejar <NNN>`: fases e tarefas → `docs/planos/NNN-<slug>.md`
4. `/implementar <NNN> [tarefa]`: uma tarefa por vez, com explicação

Não pule etapas sem o Gustavo pedir. Se uma decisão nova surgir no meio do caminho, pare, pergunte e registre um ADR.

Skills de apoio (de [mattpocock/skills](https://github.com/mattpocock/skills), instaladas via `skills-lock.json` e adaptadas):
- `/grill-me`: entrevista em rodadas para fechar todas as decisões de um plano. `/analisar` e `/revisar-analise` usam o `grilling` internamente.
- `/grill-with-docs`: o mesmo, mas também atualiza o `GLOSSARY.md` e os ADRs durante a conversa.
- `/wait-what`: quando uma explicação não ficou clara, explique de novo em português simples e com contexto.
- `GLOSSARY.md` (raiz): a linguagem ubíqua do domínio. Use os termos dele no código e nas conversas.

Atenção: `npx skills update` sobrescreve as adaptações locais (`wait-what`, `domain-modeling`). Confira o diff depois de atualizar.

## Como trabalhar neste projeto

### Decisões são do Gustavo
- Antes de qualquer decisão de arquitetura, biblioteca ou padrão, apresente de 2 a 3 opções com prós e contras e uma recomendação, e **espere a escolha** antes de implementar.
- Trabalhe em passos pequenos e combinados; nunca implemente uma etapa inteira de uma vez.

### Claude escreve o código e explica
- O Claude implementa o código; o Gustavo revisa.
- Depois de cada alteração, explique **o que** foi feito, **por que** e **como funciona por baixo** (o que o Spring, o Hibernate, o Postgres ou o Docker fazem).
- Relacione os conceitos com o mercado: entrevistas, produção, erros comuns.
- Use os termos técnicos em inglês quando forem os termos de mercado, explicando-os em português.
- Ao final de cada tarefa, resuma os conceitos e sugira de 1 a 3 perguntas de fixação.
- Commits só quando o Gustavo pedir.

## Contexto técnico
- Java 21, Spring Boot 4, Maven, Spring Data JPA (Hibernate), PostgreSQL 17 via Docker Compose.
- Multi-tenant com **banco por tenant**, em dois servidores:
  - `postgres-auth` (porta 5432): banco `autenticador` (usuários e cadastro de tenants com os dados de conexão de cada um).
  - `postgres-tenants` (porta 5433): um banco por cliente (`parking_<slug>`), com dois papéis por Empresa (ADR 0021): `parking_<slug>_owner` (sem login, dono das tabelas; as migrations rodam como ele, pelo provisionador com `SET ROLE`) e `parking_<slug>_app` (o login do pool, só `SELECT/INSERT/UPDATE/DELETE`).
- Pools das Empresas num cache do Caffeine com despejo, e `CONNECTION LIMIT` = instâncias × 5 + 2 (`myparking.tenancy.instances`, ADR 0022).
- Autenticação (plano 003): login com e-mail e senha, JWT num cookie `HttpOnly` e Sessão no banco; a **Empresa** da requisição vem só do JWT (nenhum header a escolhe). No `dev`, use a API pelo `curl` com `docs/scripts/login.sh`; os Gestores das Empresas de demonstração recebem o Convite no Mailpit (`localhost:8025`).
- Observabilidade (plano 006, ADRs 0024 a 0027): logs, traces e métricas por OTLP para o `grafana/otel-lgtm` do compose (Grafana em `localhost:3000`, só local, login `GRAFANA_ADMIN_USER`/`PASSWORD` do `.env`). O `requestId` e a Empresa vão nos spans e nos logs; a métrica HTTP leva só o `tenant` (nunca o Usuário). O SQL aparece por pool (`auth`, `provisioner`, `tenant-<slug>`), sem os valores. O dashboard "MyParking API" é provisionado de `docker/lgtm/dashboards/myparking.json`; `docs/scripts/gerar-trafego.sh` dá tráfego a ele.
- Pacotes organizados por feature: `platform` (cadastro de Empresas, no autenticador), `tenancy` (roteamento e provisionamento por Empresa), `tenant` (o que vive no banco de cada Empresa: `unit`, `pricing`, `stay`), `vehicle` (Catálogo de veículos) e `shared`.
- Marcas e modelos de veículos vêm de dados próprios (`src/main/resources/vehicle-catalog.json`, carregado em memória), sem API externa.
