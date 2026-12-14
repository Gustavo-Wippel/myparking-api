# 0016: Guardar senhas com Argon2id e exigir o NIST mais composição

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [003](../analises/003-autenticacao.md)

## Contexto e problema
Com o login, a API passa a guardar senhas. Era preciso escolher o algoritmo de hash e as regras de senha. O padrão mudou em 2025: o NIST SP 800-63B-4 pede senhas longas, sem regras de composição, e recusa as de listas conhecidas.

## Fatores de decisão
- Um vazamento do banco não pode entregar as senhas (hash lento e com *salt*).
- Poder trocar de algoritmo no futuro sem invalidar as senhas antigas.
- A expectativa dos clientes e do Gustavo sobre o que é uma senha forte.

## Opções consideradas
Hash:
1. **Argon2id**
2. bcrypt

Regras:
1. NIST SP 800-63B-4 puro: 15 a 64 caracteres, sem composição, lista de senhas comuns
2. Mínimo de 8, com composição
3. **NIST mais composição**

## Decisão
- **Hash:** Argon2id, pelo `DelegatingPasswordEncoder` do Spring Security (o algoritmo fica gravado junto do hash, `{argon2}...`, e pode ser trocado depois). O `Argon2PasswordEncoder` exige o BouncyCastle; o Spring Security 7 também tem uma alternativa baseada no Password4j.
- **Regras:** 15 a 64 caracteres, com pelo menos uma letra maiúscula, um número e um caractere especial, aceitando espaços e acentos, e fora da lista de senhas comuns do projeto. A composição é exigência do Gustavo: "isso é indispensável".

### Consequências
- **Boas:** o algoritmo recomendado pelo OWASP; senhas longas.
- **Ruins (e como lidamos com elas):**
  - **Desvio consciente do NIST**, que diz que o sistema não deve (*SHALL NOT*) exigir composição, porque ela leva a senhas previsíveis como `Senha@123`. Aceito: com o mínimo de 15 caracteres, o efeito é menor. Fica registrado para a pergunta na apresentação.
  - Cerca de 19 MiB de memória por login; muitos logins simultâneos somam memória.
  - **Evolução:** recusar senhas vazadas pelo *Have I Been Pwned* (o Spring Security 7 traz o `CompromisedPasswordChecker`).

## Prós e contras das opções
### Argon2id
- Bom, porque é a primeira opção do OWASP (mínimo de 19 MiB e 2 iterações) e encarece o ataque com placas de vídeo (*memory-hard*).
- Ruim, porque exige uma dependência e gasta memória por login.

### bcrypt
- Bom, porque é o padrão do Spring, sem dependência.
- Ruim, porque o OWASP o reserva para sistemas legados, e ele corta senhas acima de 72 bytes.

### NIST puro
- Bom, porque é a referência atual e evita senhas previsíveis.
- Ruim, na visão do Gustavo, porque permite senhas sem número nem símbolo.

### Mínimo de 8 com composição
- Bom, porque é familiar aos usuários.
- Ruim, porque gera senhas curtas e previsíveis.

### NIST mais composição
- Bom, porque une o tamanho do NIST à expectativa dos clientes.
- Ruim, porque contraria o NIST na composição.

## Referências
- [OWASP: Password Storage Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)
- [NIST SP 800-63B-4: Authenticators](https://pages.nist.gov/800-63-4/sp800-63b/authenticators)
- [Spring Security 7: Password Storage](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html)
