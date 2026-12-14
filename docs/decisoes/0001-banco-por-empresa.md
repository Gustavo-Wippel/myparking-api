# 0001: Isolar cada Empresa em um banco próprio, separado do autenticador

- **Status:** aceito
- **Data:** 2026-12-03
- **Decidido por:** Gustavo
- **Análise de origem:** [001](../analises/001-multi-tenant.md)
- **Complementado por:** [0013](0013-autenticador-so-autentica.md) (o autenticador guarda só o necessário para autenticar; o cadastro do **Usuário** na **Empresa** mora no banco dela)

## Contexto e problema
O MyParking é um SaaS em que várias **Empresas** usam a mesma API. Os dados de uma **Empresa** nunca podem ser vistos por outra, e o projeto precisa demonstrar uma arquitetura multi-tenant próxima da realidade de produção.

## Fatores de decisão
- Isolamento forte entre **Empresas** (requisito de segurança e objetivo do PDI).
- Um erro de programação (ex.: um `WHERE` esquecido) não pode expor dados de outra **Empresa**.
- Simular um ambiente de produção com mais de um servidor de banco.

## Opções consideradas
1. Banco por **Empresa** (*database per tenant*)
2. Schema por **Empresa** (*schema per tenant*), num único banco
3. Tabelas compartilhadas com coluna `tenant_id` (*shared schema*)

## Decisão
Escolhida: **banco por Empresa**, porque oferece o maior isolamento e torna o mecanismo de roteamento explícito, que é o principal conceito a ser demonstrado.

Topologia:
- **Servidor do autenticador** (`postgres-auth`): banco `autenticador`, com o cadastro de **Empresas** (e, no próximo ciclo, **Usuários** e **Vínculos**).
- **Servidor das Empresas** (`postgres-tenants`): um banco por **Empresa**.
- O cadastro de cada **Empresa** guarda o host, a porta e o banco dela, para que no futuro existam vários servidores de **Empresas** sem migrar dados.

### Consequências
- **Boas:** o isolamento é físico; um bug de consulta não cruza **Empresas**; cada **Empresa** pode ser copiada (backup), restaurada ou movida sozinha.
- **Ruins (e como lidamos com elas):**
  - N bancos, N pools e N migrações. Por isso: pools pequenos e criados sob demanda, e migrações automáticas na inicialização da API.
  - Relatórios que cruzam **Empresas** ficam inviáveis. Foi aceito: toda requisição opera em uma única **Empresa** (RN-01).
  - O limite de conexões do servidor (`max_connections`, 100 por padrão) é dividido entre todas as **Empresas**.

## Prós e contras das opções
### Banco por Empresa
- Bom, porque o isolamento é máximo e cada **Empresa** pode receber backup e restauração individuais.
- Ruim, porque o custo operacional é maior (conexões, migrações, provisionamento).

### Schema por Empresa
- Bom, porque é um único banco, com menos conexões e isolamento razoável.
- Ruim, porque um erro de `search_path` pode cruzar **Empresas**, e o PostgreSQL perde desempenho com milhares de schemas.

### Coluna `tenant_id`
- Bom, porque é o mais barato e simples de operar, e escala para milhares de **Empresas** pequenas.
- Ruim, porque o isolamento depende de nunca esquecer o filtro; um `WHERE` esquecido vaza dados.

## Referências
- [AWS Well-Architected SaaS Lens: SEC 2](https://wa.aws.amazon.com/saas.question.SEC_2.en.html)
- [AWS: Práticas de segurança em SaaS multi-tenant](https://aws.amazon.com/blogs/security/security-practices-in-aws-multi-tenant-saas-environments)
