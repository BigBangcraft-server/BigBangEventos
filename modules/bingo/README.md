# BigBangEventos Bingo

Minigame server-side de captura e mineração para Fabric 1.21.1 e Cobblemon 1.8.4. Instale o core deste checkout e o módulo `bigbangeventos-bingo` no servidor. Com uma versão do BigMinecraftAddons que oferece a API de grade nos dois lados, a cartela abre no celular preservando suas linhas e colunas; passe o cursor sobre uma célula para ler a missão. Versões anteriores continuam usando `service_v1`; sem o Addons, o menu abre como inventário vanilla. A entrada, a saída e a recuperação do inventário continuam sob responsabilidade da arena do Bingo.

```shell
./gradlew --no-daemon :build :modules:bingo:build
```

## Operação

- `/bingo modelos` lista as 30 cartelas e a cartela padrão.
- `/bingo iniciar [modelo]` abre a rodada. `/bingo cancelar` devolve os jogadores e inicia a regeneração. Esses comandos exigem permissão de operador.
- `/bingo` abre a cartela e a entrada pelo menu. `/bingo entrar` e `/bingo sair` permitem operar pelo chat. Durante a limpeza, `/bingo` mostra o progresso.
- Edite `arena.yml`, `modelos.yml` e `bingo.yml` em `config/bigbangeventos/modules/bingo/`. Use `onWin` para comandos de prêmio com `%player%`. A cartela, o kit e as regras são congelados na abertura.

A arena tem 500 × 500 blocos, [praça projetada no BigBangBuilder](docs/arena-spawn.schem), minérios superficiais e spawns voltados às metas pendentes. Lendários, míticos e PvP ficam bloqueados por padrão. A equipe Pokémon é preservada. O kit padrão tem picareta, armadura de ferro, 30 Poké Balls, 5 Great Balls e 16 bifes. Os prêmios são executados depois do retorno ao inventário original.

A morte devolve o jogador ao ponto original antes de gerar drops. No próximo login após desconexão ou reinício, o core restaura os participantes pelo cofre. No fim da rodada, o servidor restaura os 1.024 chunks da arena e só libera nova abertura após salvar a dimensão. Se a tarefa for interrompida, o marcador em `<mundo>/data/bigbang-bingo.reset` permite retomar o trabalho.

## Migração do BigBangCobbleEvents

Atualize o core e retire a edição antiga do Bingo do BigBangCobbleEvents antes de instalar o módulo. O carregador rejeita a combinação com as versões do BigBangCobbleEvents que também registram o Bingo.

Mantenha o mesmo mundo e a pasta de configuração durante a troca. A dimensão `bigbangcobbleevents:bingo`, o diário `<mundo>/data/bigbang-bingo.json` e o marcador de regeneração mantêm os mesmos identificadores. O módulo copia os três YAML antigos quando ainda não há arquivos no diretório novo. Novas entradas usam `<mundo>/bigbangeventos/arena-vault/`. O core também recupera cofres de `<mundo>/bigbangcobbleevents/vault/` e `<mundo>/bigbang-bingo/vault/`.

## Reutilizar em outro módulo

A classe `EventArena` do core recebe a dimensão exclusiva, spawn, limites, comandos permitidos e as operações de proteção e restauração do módulo. `enter` recebe o kit por slot, `leave` devolve o inventário original e `endRound` registra a regeneração persistente. Cada módulo mantém seu próprio diário. O core rejeita a entrada em um evento comum enquanto o mesmo jogador tiver um cofre de arena pendente, e a arena rejeita inscrições com snapshot de evento comum ativo.
