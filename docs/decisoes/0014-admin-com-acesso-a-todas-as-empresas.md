# 0014: O Admin da plataforma pode atuar em qualquer Empresa

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [003](../analises/003-autenticacao.md)
- **Substitui:** a RN-05 da [análise 001](../analises/001-multi-tenant.md) ("o **Admin da plataforma** não acessa dados operacionais das **Empresas**")

## Contexto e problema
A análise 001 separou o **Admin da plataforma** dos dados das **Empresas**: ele cadastra e suspende **Empresas**, mas não lê **Unidades** nem **Estadias**. No ciclo de autenticação, o Gustavo reviu a regra: o **Admin** é "um cara de projetos", e o contrato com as **Empresas** prevê o acesso aos dados ("querendo ou não, vou ter acesso aos dados dos clientes").

## Fatores de decisão
- O suporte e a implantação precisam resolver problemas dentro de uma **Empresa**.
- Menor privilégio (OWASP): uma conta comprometida deve expor o mínimo possível.
- LGPD: a placa ligada a uma pessoa é dado pessoal.
- Transparência para a **Empresa** sobre quem mexe nos dados dela.

## Opções consideradas
1. Só a plataforma, sem dados operacionais (análise 001)
2. Entrar em qualquer **Empresa**, com toda ação registrada como do **Admin** (meio-termo)
3. **Fazer tudo, em qualquer Empresa**

## Decisão
Escolhida: **opção 3**, com o registro da opção 2.

- O **Admin** escolhe no login a "Plataforma" ou qualquer **Empresa** `ACTIVE`, e nela tem os poderes do **Gestor**.
- Na primeira vez que entra numa **Empresa**, ganha um cadastro no banco dela ([0013](0013-autenticador-so-autentica.md)), para o "quem fez" ter chave estrangeira.
- Esse cadastro aparece na lista de **Usuários** do **Gestor**, marcado como "Admin da plataforma"; o **Gestor** não pode revogá-lo nem mudar o **Perfil** dele.
- As ações do **Admin** aparecem como feitas por ele.

### Consequências
- **Boas:** o suporte resolve qualquer problema sem depender do **Gestor**; a **Empresa** vê quando o **Admin** entrou e o que fez.
- **Ruins (e como lidamos com elas):**
  - Uma conta de **Admin** comprometida (phishing, senha reaproveitada) expõe os dados de todas as **Empresas**. O vazamento de uma conta é mais comum que a invasão do servidor. Mitigação: senhas fortes ([0016](0016-senhas-argon2id-e-regras.md)), bloqueio por tentativas e ações registradas; **MFA** como melhoria futura, pedida pelo Gustavo.
  - O teste `platformResponsesCarryNoCredentialsNorOperationalData` continua valendo: ele cobre as respostas dos endpoints `/platform`, que seguem sem dados das **Empresas**. O acesso do **Admin** aos dados é por uma **Sessão** numa **Empresa**, não pela plataforma.

## Prós e contras das opções
### Só a plataforma
- Bom, porque é menor privilégio: uma conta de **Admin** comprometida não lê dado nenhum das **Empresas**.
- Ruim, porque o suporte precisa de outro caminho (o "acesso com consentimento" que a análise 001 deixou para o futuro).

### Qualquer Empresa, com registro
- Bom, porque resolve o suporte e deixa rastro.
- Ruim, porque a conta de **Admin** continua expondo todas as **Empresas**.

### Fazer tudo
- Bom, porque é o que o contrato prevê e o mais simples de operar.
- Ruim, porque concentra o risco numa conta só, até existir MFA.

## Referências
- [OWASP: Authorization Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html)
- [AWS Well-Architected SaaS Lens: The isolation mindset](https://docs.aws.amazon.com/wellarchitected/latest/saas-lens/isolation-mindset.html)
