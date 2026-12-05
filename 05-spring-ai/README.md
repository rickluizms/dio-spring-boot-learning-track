# Assistente financeiro com contexto e confirmação

Evolução do lab **Spring AI — budgeting**, do bootcamp Itaú Java com Inteligência Artificial. O assistente entende gastos e consultas em português por texto ou áudio, mantém contexto e só registra uma transação após confirmação explícita.

## O que mudou

- Conversas e propostas persistidas no banco, com contexto das últimas 20 mensagens.
- Interpretação estruturada por **Tool Calling**: o modelo escolhe uma ferramenta e fornece argumentos tipados.
- Preparação de gastos incompletos, esclarecimento de campos ausentes, correção, cancelamento e substituição explícita.
- Gravação controlada pelo Java, separada das ferramentas acessíveis à IA.
- Consultas e totais calculados em Java; propostas pendentes não entram nos resultados.
- Correção monetária: entrada e banco em **centavos**, resposta JSON em **reais** com `BigDecimal`.
- Texto e áudio compartilham a mesma coordenação; a resposta MP3 original permanece disponível.

## Tecnologias e arquitetura

Java 25, Spring Boot 4.0.5, Spring AI 2.0.0-M4, Gradle Wrapper e MySQL. O modelo de chat é `gpt-4o-mini`, a transcrição usa `whisper-1` e a voz usa `gpt-4o-mini-tts`.

O domínio mantém transações e categorias. Os casos de uso coordenam propostas, confirmação e consultas. Os adaptadores implementam HTTP, OpenAI e persistência JPA.

Fluxo:

```text
Texto ou áudio → transcrição quando necessária → memória + proposta atual
→ IA seleciona uma ferramenta permitida → proposta ou consulta
→ resposta ao usuário → confirmação explícita → gravação atômica
```

A IA NÃO recebe uma ferramenta de gravação. Seus argumentos produzem uma decisão estruturada; a aplicação valida os dados e aplica a transição de estado. Para consultas, a IA recebe resultados reais das ferramentas e explica esses resultados; o campo `data` também expõe os dados calculados.

A execução recursiva automática de ferramentas está desativada. Cada turno permite uma única ferramenta: preparar ou corrigir um gasto usa uma chamada ao modelo; consultas permitem uma segunda chamada apenas para explicar o resultado, com ferramentas desabilitadas nessa etapa. Uma resposta que tente executar outra ferramenta é rejeitada.

## Executar no Windows

Este módulo deve ser executado a partir da sua própria pasta, `05-spring-ai`.

Foi preparado um JDK isolado em `D:\Tools\java\jdk-25.0.5.1+2`. O script usa esse JDK e mantém o cache do Gradle em `D:\Tools\gradle-cache`, sem modificar o Java padrão do Windows.

Configure a chave apenas no ambiente local:

```powershell
$env:OPENAI_API_KEY = 'sua-chave-local'
.\run.ps1 -Action run
```

Para outro JDK 25:

```powershell
.\run.ps1 -Action run -JdkHome 'D:\caminho\jdk-25'
```

Você também pode colocar `OPENAI_API_KEY=sua-chave-local` no arquivo `.env` desta pasta. O `run.ps1` carrega esse arquivo e dá prioridade à chave nele sobre a variável já existente no ambiente. Copie o formato de `.env.example`; não coloque chaves nos arquivos versionados. O `.env` está ignorado pelo Git. Ao executar o Gradle diretamente, exporte a variável, pois Spring não carrega `.env` automaticamente.

Com Docker disponível, o suporte do Spring Boot usa o `compose.yml` para iniciar o MySQL na porta 3307, com volume persistente. As credenciais do Compose são exclusivas de desenvolvimento local.

Se já houver um MySQL externo, desative o Compose e configure a conexão:

```powershell
$env:SPRING_DOCKER_COMPOSE_ENABLED = 'false'
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://localhost:3307/transaction'
$env:SPRING_DATASOURCE_USERNAME = 'app'
$env:SPRING_DATASOURCE_PASSWORD = 'configure-localmente'
.\run.ps1 -Action run
```

A inicialização mantém `ddl-auto=update`, conforme a base do lab, e adiciona as tabelas `assistant_conversation`, `assistant_message` e `assistant_proposal`. Não altera a unidade dos dados existentes: `amount` sempre representa centavos.

## Conversa por texto

`POST /assistant/messages`, com JSON:

```json
{"text":"Gastei cinquenta reais no supermercado"}
```

A resposta contém `conversationId`, `reply`, `status`, `pendingTransaction`, `transactionId`, `transcription` e `data`. A proposta inclui descrição, categoria, `amountCents: 5000` e `amount: 50.00`. O cabeçalho `X-Conversation-Id` também identifica a conversa.

Omita `conversationId` para criar uma conversa. Reutilize o identificador recebido nos próximos turnos, inclusive após reiniciar a aplicação:

```powershell
$base = 'http://localhost:8080'
function Send-Message($text, $conversationId) {
    $body = @{ text = $text }
    if ($conversationId) { $body.conversationId = $conversationId }
    Invoke-RestMethod -Uri "$base/assistant/messages" -Method Post `
        -ContentType 'application/json; charset=utf-8' `
        -Body ([System.Text.Encoding]::UTF8.GetBytes(($body | ConvertTo-Json)))
}
$proposal = Send-Message 'Gastei cinquenta reais no supermercado'
$id = $proposal.conversationId
Send-Message 'Não, foram quinze reais' $id
Send-Message 'confirmo' $id
Send-Message 'Quanto gastei no mercado?' $id
Send-Message 'E na farmácia?' $id
```

Exemplo de interação:

1. “Gastei cinquenta” → solicita descrição e categoria.
2. “Foi em compras no mercado” → apresenta proposta de R$ 50,00 e pede confirmação.
3. “Não, foram quinze reais” → altera somente o valor e pede confirmação novamente.
4. “Confirmo” → grava exatamente uma transação de 1.500 centavos.
5. “Confirmo” novamente → informa que já foi registrada, sem duplicar.

As confirmações aceitas são frases explícitas: `sim`, `confirmo`, `confirmar`, `sim confirmo`, `pode registrar`, `pode salvar`, `pode confirmar`, `sim pode registrar` e `sim pode salvar`. Acentos, caixa e pontuação são normalizados. Uma frase como “sim, mas foram quinze reais” segue para interpretação como correção e não grava automaticamente.

`cancela`, `cancelar`, `cancele`, `pode cancelar`, `não`, `não confirmo`, `não registrar` e `não salve` cancelam uma proposta pendente.

Há uma proposta pendente por conversa. Um novo gasto não substitui automaticamente a proposta; use “substituir pelo gasto de vinte reais na farmácia”. A nova proposta também exige confirmação.

## Áudio e resposta falada

`POST /assistant/audio` recebe multipart com `file` e `conversationId` opcional. Retorna o mesmo JSON da conversa textual, com a transcrição:

```powershell
curl.exe -X POST http://localhost:8080/assistant/audio `
  -F "file=@D:/audios/gasto.mp3" -F "conversationId=IDENTIFICADOR_RECEBIDO"
```

`POST /transactions/ai` mantém o retorno MP3 e aceita os mesmos campos:

```powershell
curl.exe -D headers.txt -X POST http://localhost:8080/transactions/ai `
  -F "file=@D:/audios/gasto.mp3" -F "conversationId=IDENTIFICADOR_RECEBIDO" `
  --output resposta.mp3
```

Guarde o `X-Conversation-Id` recebido nos cabeçalhos. Este endpoint também pede confirmação; uma chamada isolada não grava imediatamente.

Arquivos devem ser não vazios e ter até 10 MB, com extensão wav, mp3, m4a, mp4, webm, ogg, flac, mpeg ou mpga. A extensão é uma validação inicial; o provedor valida o conteúdo real.

Se a transcrição ou interpretação falhar, a proposta anterior permanece disponível. Se a síntese de voz falhar após uma confirmação, o endpoint retorna **HTTP 502 com JSON**, incluindo o resultado financeiro e o identificador da transação. Confira o status e o Content-Type antes de tratar a resposta como MP3. Uma nova confirmação não duplica a transação.

## Ferramentas e limites

| Ferramenta | Responsabilidade |
|---|---|
| `prepare_transaction` | Interpretar um novo gasto, com campos ausentes representados por null |
| `correct_proposal` | Interpretar campos explicitamente corrigidos ou completados |
| `replace_proposal` | Preparar substituição explicitamente solicitada |
| `list_transactions` | Consultar transações registradas |
| `transaction_totals` | Calcular total, quantidade e totais por categoria |
| `category_summary` | Comparar os totais das categorias |
| `ask_clarification` | Solicitar esclarecimento |
| `multiple_expenses` | Orientar a informar um gasto por vez |
| `unsupported_request` | Identificar solicitações fora das capacidades disponíveis |

Categorias: `GROCERIES` (mercado), `PHARMA` (farmácia) e `AUTO` (automóvel). Consultas sem categoria consideram todas elas. A IA não deve forçar restaurantes ou aluguel nessas categorias.

Estados de resposta: `READY`, `NEEDS_CLARIFICATION`, `NEEDS_REPLACEMENT_CONFIRMATION`, `AWAITING_CONFIRMATION`, `ANSWERED`, `CONFIRMED`, `CANCELLED`, `UNSUPPORTED` e `ERROR`.

Uma conversa inexistente retorna 404. Mensagens devem ter de 1 a 4.000 caracteres; descrições, até 255. A proposta só pode ser confirmada com valor positivo, descrição e categoria válidos.

Não há suporte a datas, pagamentos, exclusão, múltiplos gastos por registro ou dados externos. A aplicação é uma demonstração local com conjunto financeiro compartilhado: separar conversas não separa usuários nem adiciona autenticação.

Os endpoints originais `POST /transactions` e `GET /transactions/{category}` permanecem disponíveis. No POST original, `amount` continua em centavos; nas respostas, os valores são reais. A confirmação é uma regra do assistente, não do cadastro REST direto.

## Memória e atomicidade

O histórico é armazenado no banco; somente as últimas 20 mensagens são enviadas ao modelo. A proposta fica em uma tabela própria e não desaparece quando sai da janela de contexto.

A conversa é bloqueada no banco durante o processamento de cada turno. Na confirmação, criação da transação e mudança da proposta para `CONFIRMED` acontecem na mesma transação de banco. Confirmações concorrentes são serializadas e retornam o mesmo identificador financeiro.

Esse desenho prioriza simplicidade para execução local. Chamadas ao modelo também mantêm o bloqueio da conversa; uma evolução para maior carga precisaria separar a chamada externa e controlar versões da proposta.

## Testes e avaliação

```powershell
.\run.ps1 -Action test
.\run.ps1 -Action evaluate
.\run.ps1 -Action package
```

- `test`: testes determinísticos sem chamadas ao OpenAI ou Docker, usando H2 em modo MySQL e adaptadores de IA simulados.
- `evaluate`: avaliação explícita com chamadas pagas ao OpenAI, usando banco H2 isolado. Verifica intenções, centavos, categorias, contexto, fluxo textual e áudio sintético.
- `package`: gera o JAR executável em `build/libs`.

O JAR usa uma conexão MySQL configurada externamente, conforme as variáveis da seção de execução. O suporte que inicia o Docker Compose automaticamente está disponível em `bootRun`, usado por `run.ps1 -Action run`.

A avaliação real para na primeira falha do provedor, evitando repetir chamadas bloqueadas. Os resultados ficam em `build/reports/ai-evaluation.md`; quando o fluxo completo passa, a resposta falada fica em `build/reports/assistant-response.mp3`. Os exemplos usados estão em `AssistantEvaluationIT`.

Os testes locais cobrem confirmação incompleta, correção, cancelamento, substituição, consultas, categorias, duplicidade, concorrência, isolamento de conversas, janela de contexto, reinicialização da aplicação com banco em arquivo, falha do provedor e falha de TTS após gravação.

Consulte [o registro de validação](docs/validacao.md) para distinguir resultados executados e limitações do ambiente. Os exemplos de integração do projeto original, terminados em `IT`, não executam na tarefa padrão para evitar consumo involuntário do provedor.

## Origem e aprendizado

Base: [DIO Spring Boot Learning Track](https://github.com/digitalinnovationone/dio-spring-boot-learning-track), módulo `05-spring-ai`. Fork: [rickluizms/dio-spring-boot-learning-track](https://github.com/rickluizms/dio-spring-boot-learning-track).

A melhoria demonstra que contexto e interpretação pertencem ao modelo, enquanto validação, cálculos e confirmação de efeitos pertencem à aplicação. Memória de conversa auxilia a interpretação; o estado persistido da proposta continua sendo a fonte de verdade.

Referências: [Spring AI Tool Calling](https://docs.spring.io/spring-ai/reference/api/tools.html) e [ChatClient](https://docs.spring.io/spring-ai/reference/api/chatclient.html). O projeto mantém seu BOM original; exemplos da documentação mais recente podem exigir adaptação à versão utilizada.
