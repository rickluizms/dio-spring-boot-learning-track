# Validação de execução com MySQL

Execução real via HTTP, Spring Boot e MySQL 9.6.0 no Docker.

Início (UTC): 2026-12-05T16:12:53.199462+00:00
Conclusão (UTC): 2026-12-05T16:18:06.688532+00:00

| Verificação | Resultado |
|---|---|
| MySQL aceita e preserva mensagens de 4000 caracteres | PASSOU |
| Texto HTTP: gasto incompleto solicita esclarecimento | PASSOU |
| Proposta completa persistida, ainda sem transação | PASSOU |
| Correção para 1500 centavos sem gravação antecipada | PASSOU |
| Consulta calcula total no MySQL sem somar a proposta pendente | PASSOU |
| Memória e proposta verificadas diretamente no MySQL antes do reinício | PASSOU |
| Proposta pendente sobrevive ao reinício real da aplicação | PASSOU |
| Confirmações HTTP concorrentes e repetidas criam exatamente uma transação | PASSOU |
| GET original devolve R$ 15,00 a partir de 1500 centavos | PASSOU |
| Consulta por IA usa o total confirmado no MySQL | PASSOU |
| POST REST original preservado com conversão exata para R$ 12,34 | PASSOU |
| Áudio HTTP real: OpenAI transcreve o arquivo e prepara a proposta no MySQL | PASSOU |
| Endpoint legado retorna MP3 real e identificador da conversa | PASSOU |
| Áudios sem confirmação não gravam transações | PASSOU |
| Transação confirmada sobrevive a novo reinício sem duplicação | PASSOU |
| JAR executável conecta ao MySQL real e atende os endpoints HTTP | PASSOU |
| Somente os registros sintéticos desta validação foram removidos | PASSOU |

Foram usados dados sintéticos. A limpeza foi limitada aos UUIDs criados nesta execução.
O arquivo MP3 de demonstração fica localmente em build/reports/mysql-validation-response.mp3.
