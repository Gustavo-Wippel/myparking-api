# 0022: Guardar os pools das Empresas num cache com despejo e dimensionar o limite por instância

- **Status:** aceito
- **Data:** 2026-12-15
- **Decidido por:** Gustavo
- **Análise de origem:** [005](../analises/005-robustez-multi-tenant-e-capacidade.md) (D16 e D17; achados M3 e M4 da [revisão 001](../revisoes/001-revisao-geral.md))
- **Complementa:** [0004](0004-menor-privilegio-nos-bancos.md) (o `CONNECTION LIMIT 10` fixo)

## Contexto e problema
Três problemas no mesmo código:
- O `CONNECTION LIMIT 10` do login da **Empresa** vale **no servidor**, somando todas as instâncias da API, e o pool é de 5 **por instância**. Com 2 instâncias o limite está cheio; com 3, a terceira recebe `too many connections for role` e responde `503`.
- O mapa de pools só cresce: cada **Empresa** acessada deixa um pool e uma thread de manutenção do Hikari vivos até a API parar.
- O pool é criado dentro do `computeIfAbsent`, com I/O (até uns 10 s), e enquanto isso outras **Empresas** no mesmo trecho do mapa esperam.

## Fatores de decisão
- A API deve poder rodar com N instâncias sem mudar código.
- Uma **Empresa** sem movimento não deve ocupar memória nem thread.
- Fechar um pool não pode derrubar uma transação em andamento: o `close()` do Hikari **aborta** as conexões em uso (`abortActiveConnections` no `HikariPool.shutdown`).
- A criação do pool de uma **Empresa** não pode atrasar as outras.

## Opções consideradas
**Dimensionamento (D16):**
1. `CONNECTION LIMIT = N × pool + folga`, com N numa configuração
2. Limite fixo e pool calculado (`(limite − folga) / N`)
3. PgBouncer na frente do servidor das **Empresas**

**Pools (D17):**
1. Caffeine `AsyncCache` com despejo por tempo sem uso
2. Mapa de `CompletableFuture` e varredura agendada, em código próprio
3. Só tirar a criação da trava, sem despejo

## Decisão
Escolhidas: **limite = N × pool + folga** e **Caffeine `AsyncCache`**.

- **Limite:** `myparking.tenancy.instances` (N, 1 no `dev`) e uma folga de 2 conexões (Flyway e um `psql` de emergência). O provisionamento aplica `CONNECTION LIMIT = N × 5 + 2` no `parking_<slug>_app`, e a subida reaplica em todas as **Empresas** provisionadas (inclusive as suspensas), porque N pode ter mudado. É um `ALTER ROLE` no servidor, sem abrir o banco delas.
- **Cache:** `AsyncCache<String, HikariDataSource>` com `expireAfterAccess` de 10 minutos. O cache guarda na hora uma "promessa" (`CompletableFuture`) e cria o pool fora da trava. Quem chega junto para a mesma **Empresa** espera a mesma promessa, e as outras não esperam nada. Uma promessa que falha sai do cache sozinha, e a próxima requisição tenta de novo (o comportamento de hoje).
- **Despejo seguro:** o *removal listener* só fecha o pool com `getActiveConnections() == 0`; com conexão em uso, adia e tenta de novo. Os 10 minutos ficam bem acima do `idleTimeout` de 2 minutos: quando é despejado, o pool normalmente já não tem conexão aberta.
- **Uma thread de manutenção para todos os pools:** um `ScheduledExecutorService` da aplicação, passado em `HikariConfig#setScheduledExecutor`. O Hikari não desliga um executor que ele não criou.
- **PgBouncer** fica registrado como evolução, para quando `Empresas × instâncias × pool` passar do `max_connections` do servidor.

### Consequências
- **Boas:** a conta de conexões fecha para qualquer N; pools e threads acompanham as **Empresas** em uso, não todas as que já foram acessadas; a criação lenta de um pool não atrasa as outras **Empresas**.
- **Ruins (e como lidamos com elas):**
  - Uma dependência nova (Caffeine), com a versão gerenciada pelo Spring Boot.
  - Uma requisição pode pegar o pool um instante antes de ele ser despejado e fechado: na conexão de um pool já fechado, a API tenta uma vez com um pool novo; teste com despejo forçado.
  - Mudar N exige reiniciar a API com a configuração nova.
  - O `max_connections` do servidor continua sendo o teto real; os pools sem conexões paradas mantêm o uso real bem abaixo da conta.

## Prós e contras das opções
### Limite = N × pool + folga (escolhida)
- Bom, porque a regra é explícita e testável, e a folga volta a existir.
- Ruim, porque depende de alguém configurar N certo.

### Limite fixo e pool calculado
- Bom, porque escalar não muda o banco.
- Ruim, porque com N grande o pool vira 1 ou 2 conexões: escalar a API piora cada instância.

### PgBouncer
- Bom, porque é a solução de mercado para muitas instâncias e muitos bancos.
- Ruim, porque é mais um serviço, o modo *transaction* quebra recursos de sessão (o *advisory lock* do Flyway) e muda o foco do ciclo.

### Caffeine AsyncCache (escolhida)
- Bom, porque resolve a criação fora da trava e o despejo com uma biblioteca testada.
- Ruim, porque é uma dependência, e o despejo roda em outra thread, depois da remoção.

### Código próprio
- Bom, porque mostra o mecanismo por dentro, sem dependência.
- Ruim, porque reimplementa código de concorrência que o Caffeine já testa.

### Só tirar a criação da trava
- Bom, porque é o mínimo de mudança.
- Ruim, porque os pools continuam vivos para sempre.

## Referências
- [HikariCP: About Pool Sizing](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing)
- [HikariCP: `HikariPool.java` (`shutdown`, `abortActiveConnections`, executor de manutenção)](https://github.com/brettwooldridge/HikariCP/blob/dev/src/main/java/com/zaxxer/hikari/pool/HikariPool.java)
- [Caffeine: Population (`get` atômico, `AsyncCache`)](https://github.com/ben-manes/caffeine/wiki/Population)
- [Java 21: `ConcurrentHashMap.computeIfAbsent`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html#computeIfAbsent(K,java.util.function.Function))
- [PostgreSQL 17: CREATE ROLE (`CONNECTION LIMIT`)](https://www.postgresql.org/docs/17/sql-createrole.html)
- [PgBouncer: configuração](https://www.pgbouncer.org/config)
