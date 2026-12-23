# Soul Knight 8.7.0 no Megler x64

## Estado em 21/12/2026

**O menu ainda não foi alcançado.** O erro inicial de `memcpy` foi superado no PC. O último teste parou durante a inicialização nativa, antes de capturar um quadro. Não houve novo deploy no Xbox nem geração de APPX.

- Branch local `codex/upstream-integration`, alterações ainda sem commit.
- Jogo `com.ChillyRoom.DungeonShooter`, versão 8.7.0 (80700), distribuído em APKM.
- O log original é do Xbox x64, Megler 0.1.0.884. Os testes posteriores usaram o probe no Windows x64 e o core ARM64 da configuração Xbox, com objetos atualizados localmente.
- Foram usados `base.apk`, `split_config.arm64_v8a.apk` e `split_UnityDataAssetPack.apk`. O split ARM32 ficou de fora. O jogo usa Unity com a atividade Java `com.chillyroomsdk.sdkbridge.BasePlayerActivity`.

## Alterações e resultados

| Área | Trabalho realizado | Resultado observado |
|---|---|---|
| DLL e core | Recompilação conjunta e atualização da ABI de lançamento de 14 para 15. A configuração do core havia ganhado campos de volume e área de transferência. | A DLL antiga reproduziu `megler_run: memcpy: guest range is not readable`. A recompilada passou desse ponto com o mesmo APK. A incompatibilidade de layout é a explicação provável. |
| Java e JNI | O probe passou a descobrir os splits ao lado do APK. Foram adaptadas chamadas de arquivos, contadores de CPU, prioridade de threads, diagnóstico de memória e rastreamento das páginas escritas. | O runtime reconheceu os três APKs, leu os sete DEX e avançou pela inicialização de `libanogs.so` e `libanort.so`. |
| CPU ARM64 | Estudo do tratamento de exceções, SVC e leitura de instruções do Jadyx em `src/core/arm/dynarmic/arm_dynarmic_64.cpp`. Implementação própria para o Android do Megler. | O diagnóstico identificou `svc #0` com x8=56, que em ARM64 significa `openat`. A execução avançou com o despacho pelo Bionic do core. |
| Registradores e escalonamento | Separação da pilha traduzida do acesso ao TEB de Windows ARM64 via x18. Preservação do contexto nas chamadas de sistema e tratamento de YIELD, WFE e WFI. | O teste passou pela falha em `mg_arm64_syscall_entry` no endereço `0x1478`. As instruções de espera cedem a vez ao escalonador cooperativo. |
| Memória | Reservas alinhadas a 64 KiB, páginas de 4 KiB, reserva em endereço específico, descarte de páginas e consulta de permissões. Falhas de execução e escrita podem consultar o gerenciador de memória do core antes de tentar novamente. | A execução avançou, mas ainda há uma escrita inválida. O descarte zera páginas graváveis sem devolver memória ao host. |
| Pthreads | Uma função retornava com diferença de 16 bytes na pilha. A entrada de thread traduzida passou a restaurar SP pelo ponteiro de quadro antes de recuperar FP e LR. | O teste passou do salto incorreto para o argumento da thread e criou outras threads. |
| Heap experimental | Foram testadas filas de blocos liberados e depois regiões de 64 KiB compartilhadas por blocos de até 4 KiB, agrupados por tamanho. | Os testes de reutilização, limpeza e rejeição de liberação duplicada passaram. A falha do jogo persistiu. |

## Último bloqueio

No último teste, `build/soul-knight/current.log`, linha 91, registra `libanort.so` na base `0x1c360000`. O arquivo `build/soul-knight/current.err` contém estes dois eventos, nas linhas 598 e 842.

```text
unmap 1c6e0000 4168
guest: guest PC 0x1c45dd38, insn f82d69d0, LR 0x1c45dcfc, SP 0x10000e32e10, x8 0x21, address 0x1c6e0040, halt 0x4, exception -1, svc -1
```

A escrita em `libanort.so+0xfdd38` atingiu um endereço 64 bytes após o início do bloco removido. O tamanho registrado é decimal, **4.168 bytes**. Esse bloco ficou fora do limite de 4.096 bytes do alocador experimental. Aumentar a quantidade de páginas pequenas mantidas em cache não cobre essa alocação.

Outra execução parou em `mg_g_free`, ao ler o tamanho no cabeçalho do bloco. Ainda falta provar se os dois sintomas têm a mesma causa. O histórico indica acesso após liberação, mas não identifica qual componente errou no controle da vida útil do bloco.

## Validação e retomada

- A suíte local do probe passou nos testes de CPU, memória, chamadas de sistema, continuação após fork, acessos exclusivos, temporizadores e escalonamento. O teste de inicialização do core passou em uma etapa anterior, com 1.299 chamadas à ponte.
- Os testes gráficos foram limitados por tempo. `MEGLER_PROBE_FRAME=1` permite gravar o último quadro em `frame.ppm`. A existência de um quadro isolado não comprova o menu. É preciso conferir a imagem.
- Os artefatos de diagnóstico em `build/soul-knight/` são locais e podem ser sobrescritos. A DLL usada pelo Visual Studio foi atualizada em uma etapa anterior. Os últimos ajustes do heap foram testados no probe e não foram validados na DLL de deploy.
- Próximo passo: registrar as threads e os locais de alocação, liberação e acesso do mesmo bloco de 4.168 bytes. Verificar a sincronização e a propriedade do bloco antes de alterar o alocador novamente. Remover o rastreamento temporário de `slab` e `unmap` antes de publicar.

Para reproduzir a partir da pasta de teste, use o probe Release no PATH e o core ARM64 atualizado. A pasta `base.apk.splits` deve estar ao lado de `base.apk`. O limite de tempo era aplicado pelo executor externo.

```powershell
$env:MEGLER_PROBE_FRAME = '1'
$layout = (Resolve-Path '..\appx-xbox-x64\layout').Path
megler-arm64-probe.exe --android-app "$PWD\megler-core-arm64.so" "$PWD\base.apk" "$layout\android-arm64" "$layout"
```

## Arquivos principais

- [Visão geral da tradução](ARM64-TRANSLATION.md)
- [Contrato de lançamento](../core/include/megler_arm64_runtime.h)
- [Chamadas de sistema e pilha ARM64](../core/src/arm64/mg_patch_arm64.c)
- [Entrada das threads Android](../core/src/bionic/mg_pthread.c)
- [Ponte, CPU, memória e probe](../tools/arm64-translation/)
## Testes locais do alocador e de pselect6

O tradutor passou a agrupar blocos de até 8 KiB em regiões de 64 KiB por classe de tamanho. Isso inclui pedidos de 4 KiB com cabeçalho. A mudança é experimental. Duas execuções no Windows x64, limitadas a 85 segundos cada, terminaram antes do primeiro quadro.

- Em `build/soul-knight/trial.log` e `trial.err`, a tabela antiga rejeitou a chamada 72 e o tradutor encerrou com `free: invalid guest allocation`.
- Em `build/soul-knight/select.log` e `select.err`, com a tabela ARM64 recompilada e pselect6 ligado a pselect, o aviso não apareceu. A thread principal falhou ao ler `0x2e8933adf2842e50` em `libanort.so + 0x10f710` (PC `0x1c55f710`, base `0x1c450000`).

A ausência do aviso não comprova que a chamada foi executada. Para verificar a hipótese de liberação duplicada é preciso rastrear também a reutilização pelo cache por thread entre as liberações. Nenhum APPX foi gerado.

### Verificação do cache por thread

O diagnóstico temporário de blocos entre 3584 e 4096 bytes registrou cinco reutilizações de um mesmo endereço em cada execução (`cache.log` e `check.log`). Não registrou uma entrada duplicada na lista livre examinada. Isso não descarta uma liberação indevida entre threads ou fora dessa faixa.

A ponte agora distingue endereço desconhecido, tipo de alocação incorreto e erro ao desmapear. Em `check.err`, a chamada a `free` recebeu `0x0b175c48`, abaixo do início do heap traduzido (`guest_heap_start = 0x10000000`) e fora do alinhamento de 16 bytes. Esse valor não pode ser a base de um bloco devolvido pelo alocador da ponte. Falta determinar se o valor já chegou incorreto à libc convidada ou se foi calculado a partir do cabeçalho do bloco. O teste terminou antes do primeiro quadro.

### Cabeçalhos de blocos ativos

Os testes temporários `origin` e `origin2` falharam em acessos à memória sem registrar uma base inválida nos caminhos de liberação monitorados. Um terceiro teste com o diagnóstico nativo `malloc-guard` habilitado no core de teste registrou **18 endereços distintos de blocos ativos com cabeçalho sobrescrito** em `build/soul-knight/guard.log`. O diagnóstico limita o número de mensagens, portanto esse total é um limite inferior.

O primeiro aviso veio após as mensagens de MultiDex e GC. O bloco `0x1d475040` tinha deslocamento `0x00040004` e tamanho `0x00040304`. O deslocamento supera o limite de duas páginas que o verificador aceita. O cálculo de uma base a partir de um deslocamento corrompido pode explicar o erro de liberação de outra execução, mas ainda não há ligação direta comprovada. A ordem dos avisos não identifica o autor da escrita.

O teste encerrou antes do primeiro quadro. O diagnóstico ficou restrito aos artefatos locais em `build/soul-knight`.

### Rastreamento de escritas no tradutor

No teste `watch2`, as primeiras mil amostras eram o marcador de liberação normal `FREED` do próprio alocador. Em separado, o verificador registrou a alteração dos 64 bytes de guarda após um bloco de 935 bytes (944 utilizáveis). A biblioteca que solicitou o bloco não identifica quem escreveu nele.

O teste `watch3` excluiu o marcador e registrou oito escritas de um byte com o mesmo PC informado pelo tradutor, dentro de `libanort.so`. Elas alteraram valores de 64 em posições compatíveis com o deslocamento do cabeçalho. O filtro usa alinhamento e tamanho, sem consultar a lista de blocos vivos. Nesta execução o verificador não confirmou esses oito endereços antes da falha. O PC do callback também pode representar o bloco traduzido, sem apontar a instrução exata.

A thread principal parou na leitura de um campo estático de referência (`sget-object`, `core/src/dvm/mg_dvm_interp_loop.h:355`). O endereço de leitura tem o padrão repetido dos testes anteriores. Ainda não foi demonstrado que uma das oito escritas produziu esse endereço. Nenhum quadro foi capturado. O rastreamento foi retirado do código após os testes.

### Trocas de contexto e execução Java

- `tls.err` não registrou divergência entre o ponteiro de thread usado pelo tradutor e a cópia do agendador ao devolver a CPU. O teste terminou em `mg_dvm_interp.c:1984`, durante a consulta a `c->fast`. A alteração experimental do agendador foi retirada.
- `nojit.log` confirmou que o core temporário executava Java inteiramente no interpretador. A leitura inválida persistiu em `mg_dvm_hook.c:177`, ao percorrer a assinatura curta do método (`m->shorty`). Isso mostra que desligar o JIT Java é insuficiente. A tradução ARM64 continuou ativa nos dois testes.
- Nenhuma das execuções capturou um quadro. Os pontos de leitura de metadados de métodos indicam onde a falha se manifestou, sem identificar sua origem.

### Isolamento dos blocos de memória

Na execução `boundary`, o probe separou as alocações do host de 1025 a 2048 bytes com lacunas sem mapeamento de pelo menos 64 bytes. O core temporário usou `malloc-guard`. O teste chegou ao limite de 85 segundos sem registrar acesso à lacuna nem apresentar um quadro.

O arquivo `boundary.log` contém **40 endereços distintos com segunda liberação detectada**, todos de blocos de 4096 bytes. Em cada par, o endereço do chamador era o mesmo nas duas liberações. Esses blocos ficam fora da faixa isolada. O diagnóstico difere da repetição de endereços vista no rastreamento comum. Em `mg_libc_mem.c`, o modo de guarda desativa o cache por thread e marca o cabeçalho como `FREED` antes de colocar o bloco em quarentena. Uma nova alocação normal reescreveria esse campo. O diagnóstico registra a segunda liberação e não a executa.

Essa evidência confirma o problema nessa execução. Ainda não prova que ele causou as alterações em blocos ativos de outras execuções. A separação experimental foi removida e o probe recompilado.

### Proteção do cache contra liberações repetidas

Em `core/src/bionic/mg_libc_mem.c`, o cache verificava somente o primeiro elemento da lista. Se A e B estivessem no mesmo grupo de tamanho, a sequência de liberações A, B, A podia reinserir A e formar um ciclo. O alocador agora usa o bit baixo do deslocamento alinhado para marcar blocos no cache. A retirada limpa a marca e o descarte recupera a base original. A proteção vale enquanto o bloco permanece no cache. Não cobre liberações simultâneas, blocos já devolvidos ao host ou endereços reutilizados.

O teste temporário `abtest` na primeira criação do cache ARM64 usou blocos de 4096 bytes. Após A, B, A, as três alocações retornaram B, A e um terceiro endereço distinto. A devolução ao host deixou o cache vazio. Os dois controles passaram (`abtest.log`). Esse teste induziu a duplicação explicitamente e foi limitado a 25 segundos.

Na execução separada do jogo (`tag.log`, `tag.err`), o MultiDex iniciou e houve leitura inválida em `0x2a002a002a00ca` antes do primeiro quadro. Não houve aviso de duplicação nessa execução. A correção do cache é parcial e não demonstra que a corrupção dos blocos ativos foi resolvida. Apenas o core ARM64 do teste foi recompilado.

## Retomada em 22/12/2026

O Soul Knight 8.7.0 continuou falhando antes do primeiro quadro no probe ARM64 do Windows x64. Esta rodada produziu diagnóstico de memória. A correção do jogo continua pendente.

| Execução em build/soul-knight | Resultado |
|---|---|
| maptest | Encontrei um teste anterior ainda sem registro neste documento. O core temporário usava mapeamento individual a partir de 4096 bytes e falhou em pop_frame, no interpretador Dalvik. |
| resume01 | O core tag reproduziu a falha em libanort.so+0x1119f8, ao desreferenciar um ponteiro inválido. |
| reads01 | O ponteiro inválido foi lido de 0x1c7e4380 e copiado para a pilha antes da falha. O rastreamento não identificou a escrita que originou o valor. |
| writes01 | A ponte recebeu uma tentativa de free em 0x79af610, abaixo do início do heap traduzido, em 0x10000000. |
| align01 | Alinhar a páginas os blocos maiores que 3584 bytes no core experimental não resolveu a falha. Uma escrita em libanort.so+0x1658c0 atingiu 0x1cf60000. |
| gap01 | Com lacunas entre alocações da ponte maiores que 256 bytes, a mesma instrução tentou escrever em 0x1f187280, 16 bytes após a base 0x1f187270. O log registra a alocação de 1096 bytes na linha 9552, a liberação na 11212 e a escrita inválida na 11379. |
| life01 | Com as mesmas lacunas e o rastreamento de chamadores no core, um bloco de 4096 bytes em 0x1d8e4b80 foi alocado por libanogs.so+0x2c0e7c e liberado por libanogs.so+0x1e1f14. Depois, mg_g_free falhou ao tentar ler o tamanho no cabeçalho em 0x1d8e4b7c. Consulte life01.log, linhas 922 e 986, e life01.err, linhas 6319, 6383 e 10803. |

As duas últimas execuções registraram acessos após liberação. Falta determinar por que a biblioteca ainda usava esses endereços e se os dois casos têm a mesma origem. O ponto de retomada é o fluxo de liberação em libanogs.so, com os chamadores registrados em life01, e a escrita em libanort.so registrada em gap01.

A instrumentação temporária foi retirada dos fontes do tradutor. Os cores experimentais e os logs ficaram em build/soul-knight. Nenhum APPX foi gerado e não houve deploy no Xbox.
