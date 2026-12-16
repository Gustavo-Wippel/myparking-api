# MyParking

Plataforma SaaS de gestão de estacionamentos. Cada **Empresa** contratante tem seus dados isolados em um banco próprio.

Termos em português. O código usa o nome em inglês indicado em _No código_ de cada termo.

## Plataforma

**Empresa**:
Um estacionamento (ou rede de estacionamentos) que contrata o MyParking. É a unidade de isolamento de dados: cada **Empresa** tem o próprio banco, e é o que tecnicamente chamamos de tenant.
_Evitar_: cliente (para a empresa contratante), conta, organização
_No código_: `Tenant`

**Empresa suspensa**:
Uma **Empresa** cujo acesso foi bloqueado (ex.: falta de pagamento). Nenhuma requisição dela é atendida, mas os seus dados são preservados até uma eventual reativação.
_Evitar_: empresa inativa, empresa cancelada
_No código_: status `SUSPENDED` da **Empresa**

**Unidade**:
Um pátio de estacionamento, em um endereço físico, que pertence a uma **Empresa**. Uma **Empresa** pode ter várias **Unidades**.
_Evitar_: filial, pátio, loja
_No código_: `Unit`

## Pessoas

**Usuário**:
Uma pessoa que acessa o sistema com login, atuando em nome de uma **Empresa** (ou da plataforma, no caso do **Admin da plataforma**). É identificada pelo e-mail, único na plataforma inteira: a mesma pessoa não tem dois **Usuários**.
_Evitar_: conta, login
_No código_: `User`

**Sessão**:
O período em que um **Usuário** fica autenticado, do login até o logout ou a expiração. Uma **Sessão** vale para uma **Empresa** só: o **Consultor** escolhe, ao entrar, em qual das suas **Empresas** vai atuar, e trocar de **Empresa** exige um novo login, com a senha. Revogar o **Vínculo** encerra na hora as **Sessões** daquela **Empresa**.
_Evitar_: login (para o período), acesso; e nunca no sentido de **Estadia**
_No código_: `Session`

**Admin da plataforma**:
**Usuário** da equipe do MyParking que cadastra, suspende e reativa **Empresas** e cadastra o primeiro **Gestor** de cada uma. Não tem **Vínculo** com nenhuma **Empresa**, mas pode entrar em qualquer uma com os poderes do **Gestor** (previsto em contrato); as ações dele ficam registradas como do **Admin**.
_Evitar_: superusuário, root
_No código_: `PLATFORM_ADMIN`

**Perfil**:
O papel de um **Usuário** dentro de uma **Empresa**: **Gestor**, **Operador** ou **Consultor**. Define o que ele pode fazer.
_Evitar_: cargo, função, permissão
_No código_: `Role`

**Vínculo**:
A ligação entre um **Usuário** e uma **Empresa**, com um **Perfil**. O **Gestor** recebe o **Vínculo** do **Admin da plataforma**, que também o revoga; os **Operadores** e os **Consultores**, do **Gestor** daquela **Empresa**, que também os revoga. O **Perfil** de um **Vínculo** pode mudar, e a mudança encerra as **Sessões** do **Usuário** naquela **Empresa**. Não existe "desativar **Usuário**": sem nenhum **Vínculo**, ele não entra.
_Evitar_: associação, acesso, membro
_No código_: `Membership`

**Convite**:
O e-mail que um **Usuário** novo recebe ao ser cadastrado, com um link para ele mesmo definir a sua senha. Ninguém define a senha de outra pessoa.
_Evitar_: senha provisória, senha padrão, ativação
_No código_: `Invitation`

**Gestor**:
**Usuário** que administra uma **Empresa** (seus **Usuários**, preços e relatórios) e acessa todas as **Unidades** dela.
_Evitar_: gerente, administrador, dono
_No código_: `MANAGER`

**Operador**:
**Usuário** que atende no estacionamento, fazendo check-in e checkout de veículos. Acessa apenas as **Unidades** atribuídas a ele.
_Evitar_: funcionário, atendente, manobrista
_No código_: `OPERATOR`

**Consultor**:
**Usuário** externo que presta serviço a uma ou mais **Empresas**, com acesso somente de leitura a todas as **Unidades** de cada uma. É o único **Perfil** que pode ter **Vínculo** com mais de uma **Empresa**.
_Evitar_: auditor, parceiro
_No código_: `CONSULTANT`

**Equipe**:
Os **Usuários** que têm ou tiveram **Vínculo** com uma **Empresa**, como aparecem para o **Gestor**: os ativos e os desligados, e o **Admin da plataforma**, se ele já entrou nela.
_Evitar_: funcionários, time
_No código_: `TeamController`, `/users`

**Cliente**:
Pessoa que paga pelo uso do estacionamento. Não tem login no sistema.
_Evitar_: motorista, usuário, consumidor
_No código_: `Customer`

## Estacionamento

**Avulso**:
**Cliente** que estaciona e paga pelo tempo que ficou, sem cadastro: basta a placa do veículo.
_Evitar_: rotativo, horista, cliente eventual

**Mensalista**:
**Cliente** cadastrado que paga um valor fixo por mês para estacionar, sem cobrança por tempo.
_Evitar_: assinante, cliente fixo

**Catálogo de veículos**:
A lista de marcas e modelos aceitos no **Check-in**, igual para todas as **Empresas**. Cada modelo é carro ou moto, e cada marca tem um modelo "Outro" para cada tipo que fabrica, para o que não estiver na lista.
_Evitar_: tabela FIPE, cadastro de veículos

**Check-in**:
O registro da entrada de um veículo numa **Unidade**, que abre uma **Estadia**.
_Evitar_: entrada, abertura de ticket

**Checkout**:
O registro da saída de um veículo de uma **Unidade**, que fecha a **Estadia** com o valor cobrado.
_Evitar_: saída, baixa, fechamento de ticket

**Estadia**:
O período em que um veículo fica numa **Unidade**, do **Check-in** ao **Checkout**. Enquanto não há **Checkout**, a **Estadia** está em aberto.
_Evitar_: sessão (que é a do **Usuário** autenticado), permanência, ticket, pátio (para os veículos que estão lá dentro)
_No código_: `Stay`

**Tabela de preços**:
Os valores que uma **Unidade** cobra de um **Avulso**: primeira hora, **Fração**, **Tolerância** e **Teto diário**, para carro e para moto.
_Evitar_: tarifa, preçário, tabela de valores
_No código_: `PriceRates` guarda os valores de um tipo de veículo (carro ou moto)

**Tolerância**:
O tempo inicial de uma **Estadia** sem cobrança (ex.: 15 minutos).
_Evitar_: carência, período grátis
_No código_: `toleranceMinutes`

**Fração**:
Cada intervalo de tempo cobrado depois da primeira hora (ex.: 15 minutos); uma **Fração** começada é cobrada inteira.
_Evitar_: período adicional, bloco
_No código_: `fractionMinutes` e `fractionPrice`

**Teto diário**:
O valor máximo cobrado a cada 24 horas de **Estadia**, contadas a partir do **Check-in**.
_Evitar_: diária máxima, limite
_No código_: `dailyCap`

**Vaga**:
O espaço para um veículo numa **Unidade**. Uma **Vaga** é de carro ou de moto: a de moto não comporta um carro.
_Evitar_: lugar, box, posição

**Capacidade**:
Quantas **Vagas** uma **Unidade** tem, de cada tipo de veículo (ex.: 40 de carro e 10 de moto). É obrigatória no cadastro da **Unidade**, e o **Gestor** a define.
_Evitar_: lotação (para o número de vagas), tamanho, limite

**Ocupação**:
Quantas **Estadias** estão em aberto numa **Unidade**, de cada tipo de veículo. Sobe no **Check-in** e desce no **Checkout**.
_Evitar_: vagas usadas, movimento

**Unidade lotada**:
Uma **Unidade** cuja **Ocupação** chegou à **Capacidade** num tipo de veículo. Ela pode estar lotada para carros e ter **Vagas** de moto livres. O que acontece no **Check-in** depende da **Política de lotação**.
_Evitar_: unidade cheia, sem vaga

**Política de lotação**:
O que a **Unidade lotada** faz com um novo **Check-in**: **recusar** (o padrão) ou **permitir acima da Capacidade** (ex.: um pátio com manobrista que empilha carros), quando a **Ocupação** passa da **Capacidade**. Cada **Unidade** tem a sua, definida pelo **Gestor** no cadastro da **Unidade**, junto com a **Capacidade**.
_Evitar_: regra de vaga, overbooking
_No código_: `overCapacityAllowed` (verdadeiro = permitir acima da **Capacidade**)

## Operação

**Id da requisição**:
O identificador de uma chamada à API, que a equipe da plataforma usa para achar os logs e a cascata (o trace) dela. Volta em toda resposta, no header `X-Request-ID`, e em todo erro. O front o mostra com o rótulo "Código:". Não é o `code` do erro (ex.: `TENANT_REQUIRED`), que diz **qual** erro aconteceu; o **Id da requisição** diz **em qual chamada**. Também não é o `traceId`, que é o id do trace no OpenTelemetry: os dois convivem (análise 006, D6).
_Evitar_: código (para este id), protocolo, número do erro
_No código_: `requestId`
