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
Uma pessoa que acessa o sistema com login, atuando em nome de uma **Empresa** (ou da plataforma, no caso do **Admin da plataforma**).
_Evitar_: conta, login
_No código_: `User`

**Admin da plataforma**:
**Usuário** da equipe do MyParking que cadastra, suspende e reativa **Empresas**. Não pertence a nenhuma **Empresa** e não acessa os dados operacionais delas.
_Evitar_: superusuário, root
_No código_: `PLATFORM_ADMIN`

**Perfil**:
O papel de um **Usuário** dentro de uma **Empresa**: **Gestor**, **Operador** ou **Consultor**. Define o que ele pode fazer.
_Evitar_: cargo, função, permissão
_No código_: `Role`

**Vínculo**:
A ligação entre um **Usuário** e uma **Empresa**, com um **Perfil**. O **Vínculo** de um **Consultor** só é concedido ou revogado pelo **Gestor** daquela **Empresa**.
_Evitar_: associação, acesso, membro
_No código_: `Membership`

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
_Evitar_: sessão, permanência, ticket, pátio (para os veículos que estão lá dentro)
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
