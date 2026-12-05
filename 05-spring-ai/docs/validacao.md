# Registro de validação

## Resultado local

A versão foi verificada com Java 25 isolado no D:, Gradle Wrapper e H2 em modo MySQL, sem Docker.

| Grupo | Testes | Resultado |
|---|---:|---|
| Fluxos de conversa e regras financeiras | 15 | Aprovados |
| Endpoints HTTP de texto, áudio e compatibilidade MP3 | 3 | Aprovados |
| Persistência após fechar e reabrir a aplicação | 1 | Aprovado |
| Adaptador OpenAI e seleção nativa de ferramentas com servidor simulado | 4 | Aprovados |
| Ferramentas e restrição a uma ação por turno | 2 | Aprovados |
| Inicialização do contexto | 1 | Aprovado |
| **Total determinístico** | **26** | **Sem falhas** |

A tarefa `bootJar` também foi executada com sucesso. Artefato local: `build/libs/budgeting-0.0.1-SNAPSHOT.jar`.

Os testes verificam que a proposta não grava transações antes da confirmação; correções exigem revisão; um conflito com outro gasto não é confirmado por um “sim” ambíguo; confirmações repetidas ou simultâneas geram uma transação; consultas não somam propostas; e a memória persiste independentemente da janela enviada ao modelo.

Também foram verificados o retorno correto de R$ 50,00 a partir de 5.000 centavos, falhas da transcrição/interpretação e retorno do resultado financeiro quando a geração de voz falha após a gravação.

## Avaliação real de IA

Foram usados os adaptadores reais do OpenAI para chat, síntese e transcrição, com dados financeiros sintéticos e banco de avaliação isolado. Nenhuma transação dessa avaliação é criada no banco de desenvolvimento.

O [relatório da avaliação](avaliacao-ia.md) registra os cenários e seus resultados. A demonstração inclui conversa textual com esclarecimento e confirmação, além do ciclo de voz: síntese de uma solicitação → transcrição → esclarecimento por voz → confirmação por voz → síntese da resposta final.

O arquivo de áudio gerado está localmente em `build/reports/assistant-response.mp3`. Ele não é versionado.

A seleção de ferramentas foi limitada por estado da conversa e a execução automática recursiva foi desativada. Cada turno executa no máximo uma ferramenta; consultas admitem uma segunda chamada ao modelo somente para explicar o resultado, sem autorizar outra ferramenta. Existe teste que simula um modelo insistindo em chamar ferramentas e confirma que não há repetição de execução.

A transcrição tem contexto em português para gastos, correções, categorias, confirmação e cancelamento. Transcrições que não correspondem a uma confirmação explícita não autorizam a gravação.

## Execução com MySQL real

A aplicação também foi executada com MySQL 9.6 no Docker, usando os endpoints HTTP e o provedor real de IA. O [relatório de execução com MySQL](validacao-mysql.md) registra confirmação concorrente, reinício, valores monetários, áudio e compatibilidade REST.

Essa execução identificou uma diferença em relação ao H2: o mapeamento original do histórico criava uma coluna `TINYTEXT`, limitada a 255 bytes. O mapeamento foi corrigido para gerar `TEXT`, e a atualização automática do esquema preservou os registros existentes. O teste HTTP confirmou a persistência de uma mensagem de 4.000 caracteres. Foi acrescentado um teste de regressão com 4.000 caracteres Unicode.

O fluxo determinístico continua usando H2 para não depender do Docker; a validação de execução complementa esses testes com o banco real.

O projeto permanece uma demonstração local: as conversas são separadas, mas o conjunto de transações é compartilhado e não há autenticação multiusuário.

## Reproduzir

Na pasta do módulo, configure `OPENAI_API_KEY` no arquivo `.env` ignorado pelo Git e execute:

```powershell
.\run.ps1 -Action test
.\run.ps1 -Action evaluate
.\run.ps1 -Action package
```

A avaliação real é explícita e pode consumir créditos do provedor. Os testes determinísticos não fazem chamadas externas.

A chave local não está incluída nos arquivos do projeto preparados para versionamento.
