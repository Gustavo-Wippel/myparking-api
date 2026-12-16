# 0004: Aplicar menor privilégio no acesso aos bancos

- **Status:** aceito
- **Data:** 2026-12-03
- **Decidido por:** Gustavo
- **Análise de origem:** [001](../analises/001-multi-tenant.md)
- **Complementado por:** [0021](0021-dono-do-banco-separado-do-login-da-aplicacao.md) (o "usuário por Empresa, dono do banco" vira dois papéis: o dono, sem login, e o da aplicação, só com DML; o provisionador passa a rodar as migrations e a conectar nos bancos das Empresas) e [0022](0022-pools-em-cache-e-limite-por-instancia.md) (o `CONNECTION LIMIT` passa a ser `N × pool + folga`)

## Contexto e problema
O banco por **Empresa** ([0001](0001-banco-por-empresa.md)) só isola de verdade se as credenciais também forem separadas. Na revisão da análise, foram encontrados três problemas:
1. A API usava superusuários (`auth_admin` e `tenants_admin`) tanto no autenticador quanto no servidor das **Empresas**.
2. O provisionamento precisa criar bancos e usuários, e a primeira ideia foi usar um superusuário para isso.
3. Por padrão, o PostgreSQL concede `CONNECT` em todo banco novo para `PUBLIC`, ou seja, para qualquer usuário. O usuário de uma **Empresa** conseguiria se conectar ao banco de outra.

## Fatores de decisão
- Uma credencial vazada deve expor o mínimo possível.
- Segredos não podem ficar em texto puro no banco nem nos logs.
- Segurança é um objetivo do PDI.

## Opções consideradas
1. Um usuário por **Empresa**, com a senha criptografada; um provisionador sem superusuário; `CONNECT` revogado de `PUBLIC`
2. Um usuário por servidor, com a credencial em variável de ambiente
3. Senha em texto puro no cadastro

## Decisão
Escolhida: **opção 1**.
- **Usuário por Empresa** (`parking_<slug>_user`), dono do banco da própria **Empresa**. A senha é gerada no provisionamento e guardada **criptografada com AES-GCM** no cadastro; a chave fica numa variável de ambiente.
- **Provisionador dedicado** (`parking_provisioner`) com `CREATEDB` + `CREATEROLE`, **sem** `SUPERUSER`. No PostgreSQL 16 ou superior, o `CREATEROLE` só gerencia os usuários que o próprio provisionador criou. Ele é usado só no provisionamento, e a senha dele fica numa variável de ambiente.
- **`REVOKE CONNECT ... FROM PUBLIC`** em todo banco de **Empresa**; só o usuário da própria **Empresa** recebe `GRANT CONNECT`.
- **`CONNECTION LIMIT 10`** no usuário de cada **Empresa** (decidido no [plano 001](../planos/001-multi-tenant.md)). Nenhuma **Empresa** consegue esgotar o `max_connections` do servidor, nem mesmo com um bug na API.
- **Autenticador** acessado por `parking_auth_app`, dono do banco `autenticador`, sem `SUPERUSER`.
- Os superusuários (`auth_admin` e `tenants_admin`) só aparecem nos scripts de inicialização do Docker e nunca são usados pela API.

### Consequências
- **Boas:** uma credencial de **Empresa** vazada expõe só aquela **Empresa**; a API nunca roda como superusuário; o isolamento vale também no nível do PostgreSQL, não só na aplicação.
- **Ruins (e como lidamos com elas):**
  - O provisionador continua poderoso: gerencia os usuários de todas as **Empresas** que criou. Mitigação: credencial dedicada e usada só no provisionamento. **Evolução futura:** tirar o provisionamento da API e colocá-lo num serviço separado.
  - É preciso gerenciar a chave de criptografia. A troca periódica da chave (rotação) fica fora deste ciclo.
  - O provisionamento fica mais complexo (criar o usuário, conceder permissões, revogar o acesso público).

## Prós e contras das opções
### Usuário por Empresa + provisionador sem superusuário + REVOKE
- Bom, porque é menor privilégio de verdade, em camadas, e demonstra criptografia de segredos.
- Ruim, porque o provisionamento fica mais complexo e é preciso gerenciar a chave.

### Usuário por servidor
- Bom, porque não há segredos no banco e é simples.
- Ruim, porque uma credencial acessa todas as **Empresas** do servidor.

### Senha em texto puro
- Bom, porque é trivial.
- Ruim, porque quem lê o autenticador acessa todas as **Empresas**. Inaceitável.

## Referências
- [PostgreSQL 17: CREATE ROLE (atributos CREATEDB e CREATEROLE)](https://www.postgresql.org/docs/17/sql-createrole.html)
- [PostgreSQL 17: Privileges (privilégios padrão de PUBLIC)](https://www.postgresql.org/docs/17/ddl-priv.html)
