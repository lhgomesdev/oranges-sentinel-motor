# OrangeSentinel Motor

**Motor antifraude** do OrangeSentinel: monta a rede de transferências em memória (JGraphT) e gera um score de risco
explicável de 0 a 100 por conta, para detectar **contas laranja** (mule accounts) usadas em golpes de Pix. Também
guarda os alertas, os parâmetros do modelo e o simulador de dados.

![Java 27](https://img.shields.io/badge/Java_27-ED8B00?style=flat-square&logo=openjdk&logoColor=white) ![Spring Boot 4.1](https://img.shields.io/badge/Spring_Boot_4.1-6DB33F?style=flat-square&logo=springboot&logoColor=white) ![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?style=flat-square&logo=postgresql&logoColor=white) ![JGraphT](https://img.shields.io/badge/JGraphT-E34F26?style=flat-square) [![CI](https://github.com/lhgomesdev/oranges-sentinel-motor/actions/workflows/ci.yml/badge.svg)](https://github.com/lhgomesdev/oranges-sentinel-motor/actions/workflows/ci.yml)

![Fila de alertas: cada conta suspeita vem com o score e os motivos](docs/img/alertas.png)

## O sistema

O OrangeSentinel é formado por quatro repositórios que funcionam em conjunto. Nenhum deles entrega o sistema
sozinho.

| Serviço | Responsabilidade | Repositório | Porta local |
|---|---|---|---|
| auth | Usuários, login, registro, emissão do JWT (RS256) e chaves públicas (JWKS) | [oranges-sentinel-auth](https://github.com/lhgomesdev/oranges-sentinel-auth) | 8081 |
| banco | Contas, chaves Pix, depósito, saque, Pix e extrato | [oranges-sentinel](https://github.com/cauaperin/oranges-sentinel) | 8080 |
| **motor** (este) | Grafo, score de risco, alertas, parâmetros e simulador | [oranges-sentinel-motor](https://github.com/lhgomesdev/oranges-sentinel-motor) | 8082 |
| frontend | Interface web em Vue.js | [oranges-sentinel-frontend](https://github.com/lhgomesdev/oranges-sentinel-frontend) | 5173 |

- **Aplicação no ar:** https://oranges-sentinel-frontend.onrender.com
- No plano gratuito do Render os serviços hibernam após 15 min sem uso e levam até cerca de 3 min para acordar.
  Abra o site e aguarde antes de demonstrar: se o motor não responder em 3 s, o banco aprova o Pix sem análise.
- **Para rodar tudo localmente**, comece pelo [passo a passo no repositório do banco](https://github.com/cauaperin/oranges-sentinel#executando-localmente).

O motor **não tem acesso aos dados do banco**: conta e usuário aparecem aqui só como ids. Tudo o que precisa das
contas ele busca pela [API interna do banco](https://github.com/cauaperin/oranges-sentinel#endpoints).

## Como o motor conversa com os outros serviços

```
cliente ──Pix──▶ banco ──POST /internal/avaliacoes/pix──▶ motor      (cada Pix, em tempo real)
                  ▲                                         │
                  └── PUT /internal/contas/riscos ◀─────────┘      (análise completa, a cada 15 min)
analista ─PATCH /api/fraude/alertas/{id}─▶ motor ──POST /internal/contas/{id}/decisao-fraude──▶ banco
```

- **Pix em tempo real:** o banco envia o status das duas contas e os recebimentos recentes da origem; o motor decide
  (`APROVAR`, `APROVAR_COM_ALERTA`, `RETER`, `RECUSAR`) com os parâmetros vigentes e abre o alerta quando for o caso.
  Se o motor estiver fora do ar o banco aprova o Pix (*fail-open*) e a análise em lote pega depois.
- **Análise em lote:** busca os Pix e saques da janela no banco, calcula as métricas (fan-in/out, taxa e velocidade
  de repasse, ciclos, betweenness, PageRank, idade da conta), aplica o modelo e devolve o risco ao banco, que
  suspende as contas laranja.
- **Decisão do analista:** quem bloqueia a conta e estorna os Pix retidos é o **banco**, dono do dinheiro. O alerta só
  é marcado como resolvido depois que o banco confirma; se ele falhar o alerta continua aberto (HTTP 502).
- **Tokens:** valida os JWT do auth pela chave pública em `AUTH_JWKS_URI`. Chamadas entre serviços usam
  `/internal/**` com o header `X-Internal-Key` (`INTERNAL_KEY`, igual nos três serviços).

## Como o motor funciona

### 1. Grafo
- **Vértices**: contas. **Arestas direcionadas**: cada Pix concluído (valor + timestamp), dentro de uma janela
  configurável (padrão: 30 dias).
- Um **multigrafo** guarda cada transação; um **grafo agregado** (uma aresta por par, peso = soma) é usado para
  graus, ciclos e centralidade.
- Saques não viram aresta (o dinheiro sai do banco), mas contam como repasse.

### 2. Métricas por conta
| Métrica | O que indica |
|---|---|
| **Fan-in** (in-degree distinto) | Padrão funil: muitas vítimas pagando a mesma conta |
| **Fan-out** (out-degree distinto) | Padrão dispersão: uma conta espalhando valores |
| **Taxa de repasse** `min(recebido, enviado) / max(...)` | A conta não retém saldo |
| **Velocidade de repasse** (FIFO: Δt entre entrada e saída) | Mediana do tempo parado e % do valor repassado em até N min |
| **Ciclos** (SCC + DFS limitada + coerência temporal) | Dinheiro dando a volta A → B → C → A em poucas horas |
| **Betweenness / PageRank** | Intermediários críticos da rede |
| **Idade da conta** | Contas recém-abertas movimentando dinheiro de terceiros |

### 3. Score
**Regressão logística simplificada** com pesos editáveis:
`score = round(100 · σ(b0 + Σ wᵢ·xᵢ))`, com as features normalizadas em [0, 1]. Em seguida, uma **árvore de
decisão** cobre os padrões inequívocos (ciclo de lavagem, funil clássico, conta de passagem) e limita contas com
pouca evidência. Toda análise guarda a **contribuição de cada feature** e **motivos em linguagem natural**.

| Score | Classificação | Efeito |
|---|---|---|
| < 50 | `NORMAL` | — |
| 50–79 | `SUSPEITA` | Aparece no ranking |
| ≥ 80 | `LARANJA` | O banco suspende a conta (`SOB_ANALISE`) e o motor abre um alerta |

### 4. Análise híbrida
- **Tempo real (a cada Pix, chamado pelo banco)**, sem montar o grafo: destino bloqueado → `RECUSADA`; destino sinalizado como laranja
  → `RETIDA` (bloqueio cautelar); origem que acabou de receber de várias contas e repassa tudo → aprova e gera alerta.
- **Completa (grafo inteiro)**: agendada (`ANTIFRAUDE_CRON`, padrão a cada 15 min) ou sob demanda via
  `POST /api/fraude/analises`.
- **Decisão do analista** (`PATCH /api/fraude/alertas/{id}`): `CONFIRMADO` bloqueia a conta e **estorna** os Pix
  retidos às vítimas; `FALSO_POSITIVO` reativa a conta e libera os valores.

### Resultado no simulador

| Métrica (no simulador) | Valor |
|---|---|
| Recall (laranjas encontradas) | **0,96** |
| Precisão (alertas que eram mesmo laranjas) | **1,00** |
| Fluxo ponta a ponta verificado | cadastro → Pix → análise → Pix retido → decisão do analista → estorno |

> Os pesos do score são definidos à mão (não treinados) e o simulador gera padrões bem separados do comportamento
> normal, por isso as métricas saem altas. Com dados reais seriam menores; o valor está em o score ser **explicável**:
> cada alerta diz por que a conta é suspeita.

![Simulador: gera clientes normais e redes de funil, dispersão, cadeia e ciclo](docs/img/simulador.png)

## Endpoints

| Método | Rota | Perfil |
|---|---|---|
| GET | `/api/fraude/contas`, `/api/fraude/contas/{id}`, `/api/fraude/contas/{id}/grafo` | analista |
| GET/POST | `/api/fraude/analises` · GET `/api/fraude/ciclos` | analista |
| GET/PATCH | `/api/fraude/alertas`, `/api/fraude/alertas/{id}` | analista |
| GET | `/api/fraude/parametros-risco` | analista |
| GET/PUT | `/api/admin/parametros-risco` | admin |
| POST/DELETE | `/api/admin/simulacao` | admin |
| GET | `/api/admin/simulacao/avaliacao`, `/api/admin/simulacao/rede` | admin |
| POST | `/internal/avaliacoes/pix` | interno (`X-Internal-Key`) |

O simulador cria os clientes no auth, as contas e transações no banco, e guarda aqui o rótulo verdadeiro de cada
conta para calcular precisão, recall e F1 do modelo.

## Roteiro de demonstração

1. Faça login como admin no [**auth**](https://github.com/lhgomesdev/oranges-sentinel-auth) (`POST /api/auth/login`) e use o token no **Authorize** do Swagger do motor.
2. Gere dados: `POST /api/admin/simulacao` com `{"seed": 42}` (clientes normais, empresas e redes de funil,
   dispersão, cadeia e ciclo). O motor cria os usuários no auth e as contas e transações no banco.
3. Rode o motor: `POST /api/fraude/analises`.
4. Veja a qualidade: `GET /api/admin/simulacao/avaliacao` (matriz de confusão, precisão, recall, F1 por cenário).
5. Explore: `GET /api/fraude/contas?classificacao=LARANJA`, `GET /api/fraude/contas/{id}` (motivos),
   `GET /api/fraude/contas/{id}/grafo` (nodes/edges prontos para Cytoscape.js ou D3), `GET /api/fraude/ciclos`.
6. Tempo real: cadastre um cliente no auth, deposite no banco e faça um Pix para a chave de uma laranja
   (`sim{idx}.{seed}@orangesentinel.sim`): o Pix volta `RETIDA`.
7. Resolva o alerta em `PATCH /api/fraude/alertas/{id}` com `{"decisao": "CONFIRMADO"}` e veja o estorno no extrato
   do cliente no banco.

Todos os usuários simulados têm a senha `simulado123`. Para recomeçar: `DELETE /api/admin/simulacao`.

## Rodando localmente

Pré-requisito: o PostgreSQL compartilhado do [repositório do banco](https://github.com/cauaperin/oranges-sentinel) no ar
(`docker compose up -d`, em `localhost:5432`).

```bash
./mvnw spring-boot:run   # perfil dev, Swagger em :8082/swagger-ui.html
./mvnw test              # integração pula sozinha sem Docker
```

Em dev os serviços esperam: auth em `:8081`, banco em `:8080`, motor em `:8082`, com a chave interna
`dev-internal-key`. Os testes usam banco e auth falsos em memória.

## Deploy (Render + Supabase)

1. Web Service a partir do `Dockerfile`, região **Virginia (US East)**.
2. Variáveis de `.env.example` (no mínimo `DATABASE_URL`, `DB_USER`, `DB_PASSWORD`, `AUTH_JWKS_URI`, `INTERNAL_KEY`,
   `BANCO_URL`, `AUTH_URL`).
3. Health check em `/actuator/health`. O Flyway cria o schema `motor` na primeira inicialização.

## Limitações conhecidas

- Os pesos do modelo são definidos manualmente (não treinados) e o simulador gera padrões bem separados do
  comportamento normal, então as métricas de avaliação saem altas.
- Os ciclos da última análise ficam em memória (somem ao reiniciar; os scores ficam no banco).
- O grafo é reconstruído em memória a cada análise: adequado para milhares de contas.
- Pix em tempo real usam só os recebimentos dos últimos 60 minutos da conta de origem.
