# 0002: Rotear com AbstractRoutingDataSource, sem banco de fallback

- **Status:** aceito
- **Data:** 2026-12-03
- **Decidido por:** Gustavo
- **Análise de origem:** [001](../analises/001-multi-tenant.md)

## Contexto e problema
Com um banco por **Empresa** ([0001](0001-banco-por-empresa.md)), cada requisição precisa chegar ao banco certo sem que o restante do código (controllers, services, repositories) saiba disso. Também foi preciso decidir o que acontece quando uma requisição chega **sem Empresa**. Durante a análise, foi proposto um banco neutro de fallback, para que health checks e load balancers não falhassem.

## Fatores de decisão
- O mecanismo precisa ser fácil de entender e de explicar (objetivo do PDI).
- *Fail closed*: na dúvida, negar. Um vazamento entre **Empresas** é o pior incidente possível.
- O load balancer precisa de um health check confiável.

## Opções consideradas
1. `AbstractRoutingDataSource` do Spring, sem fallback
2. `AbstractRoutingDataSource` com um banco neutro de fallback
3. Multi-tenancy nativo do Hibernate (`MultiTenantConnectionProvider` + `CurrentTenantIdentifierResolver`)

## Decisão
Escolhida: **`AbstractRoutingDataSource` sem fallback**. Sem **Empresa** identificada, a requisição é recusada com um erro explícito. Não existe `defaultTargetDataSource`.

O health check, que motivou a proposta do fallback, é resolvido de outra forma:
- A readiness e a liveness (`/actuator/health`) usam o `DataSource` **fixo do autenticador**, que não passa pelo roteador.
- A saúde dos bancos das **Empresas** aparece no health só como informação: se o banco de uma **Empresa** cair, a instância continua atendendo as demais e não é tirada do load balancer.
- **Nota da T5.1 (2026-12-09):** o Gustavo tirou o health check do escopo (é infraestrutura, e o projeto não é implantado). A decisão de não ter fallback continua valendo por si só (nunca servir o banco de "alguma" **Empresa**). Se um dia o health check voltar, ele segue o desenho acima.

### Consequências
- **Boas:** um bug que perca a **Empresa** falha de forma alta e clara, em vez de gravar dados no lugar errado. O mecanismo fica concentrado numa classe.
- **Ruins (e como lidamos com elas):**
  - O Hibernate não sabe do tenant, então o cache de segundo nível não separa por **Empresa**. Não usaremos cache de segundo nível.
  - Todo caminho que acessa o banco das **Empresas** precisa ter a **Empresa** definida antes, inclusive tarefas fora de requisições HTTP. Por isso: `open-in-view` desligado e o contexto limpo no `finally` do filtro.
  - **Aviso para o futuro:** não adicione um fallback "para corrigir o health check". O motivo está acima.

## Prós e contras das opções
### `AbstractRoutingDataSource` sem fallback
- Bom, porque é simples, explícito, funciona com JPA e JDBC e falha fechado.
- Ruim, porque não traz a integração nativa do Hibernate.

### `AbstractRoutingDataSource` com banco neutro
- Bom, porque nenhuma chamada sem **Empresa** dá erro de conexão.
- Ruim, porque um bug que perca a **Empresa** vira silencioso: com tabelas no banco neutro, os dados vão para um banco "de ninguém" (*fail open*); sem tabelas, o erro fica obscuro.

### Multi-tenancy nativo do Hibernate
- Bom, porque o Hibernate recusa sessões sem tenant e separa o cache de segundo nível.
- Ruim, porque exige mais interfaces e configuração, e a documentação do Hibernate 7 para banco por tenant é escassa. Fica como evolução possível.

## Referências
- [Spring: Dynamic DataSource Routing](https://spring.io/blog/2007/01/23/dynamic-datasource-routing/)
- [Baeldung: AbstractRoutingDataSource](https://www.baeldung.com/spring-abstract-routing-data-source)
- [Spring: Hibernate multitenant com Spring Data JPA](https://spring.io/blog/2022/07/31/how-to-integrate-hibernates-multitenant-feature-with-spring-data-jpa-in-a-spring-boot-application)
