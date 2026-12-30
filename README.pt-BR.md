# xml-reader (Java 21 + Maven)

*[🇺🇸 English version](README.md)*

Projeto de exemplo estruturado com Maven para:

- Leitura de XML com **Jackson Dataformat XML**
- Geração de **Uber-JAR** (Shade) para uso com `jpackage`
- Build de executável nativo com **GraalVM Native Image**
- Geração de instalador com **jpackage** (Linux/macOS/Windows)

## Arquitetura

O projeto é um reactor Maven multi-módulo com 4 módulos e dependência acíclica entre eles: `core`
e `translate` não dependem de nada no projeto; `frama-c` depende dos dois; `cli` depende dos três.

```mermaid
flowchart TB
    AB["Atelier B<br/>(external tool via plugin.etool)"] -->|"caminho bdp"| CLI

    subgraph CLI["cli (artifactId xml-reader)"]
        direction TB
        MAIN["Main"]
        PIPE["B2ACSLPipeline"]
        MAIN --> PIPE
    end

    subgraph FRAMAC["frama-c"]
        direction TB
        FCR["FramaCRunner"]
        POST["Estágios de pós-processamento<br/>de merged_code.c"]
        FCR --> POST
    end

    subgraph TRANSLATE["translate"]
        direction TB
        BXML["bxml.* + AcslGenerator"]
        LIB["AcslLibIncludes /<br/>LibManifest"]
        BXML --> LIB
    end

    subgraph CORE["core"]
        direction TB
        UI["ui.* (diálogos Swing)"]
        CFG["B2AcslConfig"]
    end

    CLI --> FRAMAC
    CLI --> TRANSLATE
    CLI --> CORE
    FRAMAC --> TRANSLATE
    FRAMAC --> CORE
    TRANSLATE --> CORE

    FRAMAC -->|"frama-c -acsl-import / -wp"| FC["Frama-C + prover SMT<br/>(CVC5 / Alt-Ergo / Z3)"]
    FC -->|"código de saída"| AB
```

`translate` é o módulo verdadeiramente standalone (zero dependências de outro módulo do
projeto) — é ele que embarca a tradução BXML → ACSL e a biblioteca `B2ACSLLib` (submódulo Git),
podendo ser consumido isoladamente por outra ferramenta JVM sem trazer Swing/AWT nem a invocação
do Frama-C junto.

## Clonar o repositório

O plugin depende da biblioteca ACSL em `translate/src/main/resources/lib`, registrada como submódulo Git apontando para [ACSL2BMethodLib](https://github.com/fagnerdias/ACSL2BMethodLib).

Clone o repositório principal já trazendo o submódulo:

```bash
git clone --recurse-submodules git@github.com:fagnerdias/B2ACSLPlugin.git
cd B2ACSLPlugin
```

Se o repositório já foi clonado sem `--recurse-submodules`, inicialize o submódulo depois:

```bash
git submodule update --init --recursive
```

## Atualizar o projeto

Para atualizar o repositório principal e o commit fixado do submódulo:

```bash
git pull
git submodule update --init --recursive
```

Para buscar a versão mais recente da biblioteca no remoto do submódulo:

```bash
git submodule update --remote translate/src/main/resources/lib
```

Revise as alterações em `translate/src/main/resources/lib` antes de fixar um novo commit do submódulo no repositório principal.

### Biblioteca ACSL no classpath

O submódulo preenche `translate/src/main/resources/lib` com o repositório completo da ACSL2BMethodLib. O plugin carrega as funções ACSL diretamente de `translate/src/main/resources/lib/B2ACSLLib` no classpath (módulo Maven `translate`).

O manifesto da biblioteca (cada declaração com tipos, arquivo e bloco axiomatic, e as declarações que ela usa, resolvidas por tipo) fica em `translate/src/main/resources/b2acsl/lib_manifest.json`. Depois de mudar a biblioteca, regenere com:

```bash
make lib-manifest
```

O `LibManifestTest` falha quando o manifesto gravado não bate mais com a biblioteca.

O mesmo alvo grava a cópia dos dados da biblioteca no B2ACSLRules: `transformations/LibManifest.atl` (arquivos, símbolos e assinaturas dummy para as regras ATL) e `tools/src/b2acsl/LibGrafo.java` (o grafo de arquivos que ordena os includes), em `RULES_DIR` (padrão `rules`). Assim, os dois tradutores escolhem e ordenam os includes da biblioteca pelos mesmos dados.

Depois de mudar `B2ACSLLib/lemmas.acsl`, prove os seus `lemma` com o Frama-C/WP. Num projeto eles são só
hipóteses, que o WP por função não prova:

```bash
make check-lemmas
```

## Pré-requisitos

- **JDK 21+** (inclui `jpackage`)
- **Maven 3.9+**
- (Opcional) **GraalVM 21+** com `native-image` instalado, para `make build-native`

No Ubuntu/Debian, para instalar o Maven:

```bash
sudo apt update && sudo apt install -y maven
```

### GraalVM Native Image (opcional)

Se você pretende gerar o executável nativo:

- Instale uma distribuição GraalVM compatível com Java 21
- Aponte `JAVA_HOME` para a GraalVM
- Garanta que o `native-image` esteja instalado

## Estrutura do projeto

O projeto é um reactor Maven multi-módulo (`pom.xml` na raiz, `packaging=pom`), dividido em 4 módulos com dependência acíclica entre si (`core`/`translate` não dependem de nada no projeto; `frama-c` depende dos dois; `cli` depende dos três):

- `core/`: diálogos Swing (`com.example.ui.*`), estimador de `-ulevel` (`com.example.analysis`), configuração tipada `B2AcslConfig`
- `translate/`: tradução BXML → ACSL (`com.example.bxml.*`, `AcslGenerator`), resolução da biblioteca (`AcslLibIncludes`, `acsl.LibManifest`); inclui o submódulo Git `translate/src/main/resources/lib/` (`B2ACSLLib/`), `translate/src/main/resources/b2acsl/lib_manifest.json` e os testes JUnit (`translate/src/test/`)
- `frama-c/`: invocação do Frama-C (`FramaCRunner`) e pós-processamento de `merged_code.c`
- `cli/`: ponto de entrada (`Main.java`) e orquestração (`B2ACSLPipeline`) — artifactId mantido como `xml-reader` (não `b2acsl-cli`) e build redirecionado para `target/` na raiz, para preservar os caminhos que `scripts/run_examples.sh`, o `Makefile` e o `plugin.etool` do Atelier B já esperavam antes do split
- `comparator/`: compara este plugin com o B2ACSLRules (especificações e resultados do WP, relatórios JSON e HTML) — ver [Comparação com o B2ACSLRules](#comparação-com-o-b2acslrules)
- `gui/`: wizard Swing que gera a especificação com o Plugin, as regras ATL ou ambos, verifica cada função com o Frama-C WP e mostra ou compara os resultados (`make gui`) — ver [gui/README.md](gui/README.md)
- `rules/`: submodule Git [B2ACSLRules](https://github.com/fagnerdias/B2ACSLRules), o tradutor B → ACSL baseado em ATL usado pelo `comparator`
- `pom.xml`: pai do reactor — propriedades compartilhadas, `<modules>`, versões de plugin
- `Makefile`: automações `build-jar`, `build-native`, `build-installer`, `clean` (usa `mvn -pl cli help:evaluate` para descobrir `artifactId`/`version` do módulo final)

## Como executar

### 1) Gerar e rodar o Uber-JAR

```bash
make build-jar
java -jar target/xml-reader-0.1.0-all.jar
```

> Observação: o nome do JAR segue o padrão `target/<artifactId>-<version>-all.jar`.

### 2) Gerar executável nativo (GraalVM)

```bash
make build-native
```

Saídas comuns:

- Linux/macOS: `target/xml-reader`
- Windows: `target/xml-reader.exe`

### 3) Gerar instalador com jpackage

```bash
make build-installer
```

O `Makefile` escolhe o tipo com base no sistema:

- Linux: `.deb` (requer ferramentas do sistema como `dpkg-deb`)
- macOS: `.dmg`
- Windows: `.exe` (pode requerer toolchain adicional dependendo do tipo escolhido)

Os arquivos ficam em `target/installer/`.

## Comparação com o B2ACSLRules

O [B2ACSLRules](https://github.com/fagnerdias/B2ACSLRules) é um segundo tradutor B → ACSL, escrito como transformações de modelos ATL. Ele está incluído como o submodule Git `rules/`, que por sua vez fixa o mesmo submodule da biblioteca (ACSL2BMethodLib); por isso, clone com `--recurse-submodules`. O módulo `comparator` roda os dois tradutores sobre o mesmo exemplo e grava relatórios JSON, além de uma visualização HTML deles. Ele compara as especificações (de forma estrutural e textual) e os resultados do Frama-C/WP, com os dois lados verificados pelo mesmo `FramaCRunner` e pelas mesmas opções de WP:

```bash
make build-rules                                  # rules/dist/b2acsl.jar (precisa dos jars ATL/EMF do Eclipse)
make compare COMPARE_ARGS="--example AddRunner"   # comparator-out/<timestamp>/AddRunner/report.json
make compare COMPARE_ARGS="--all --timeout 10"    # todos os exemplos + comparator-out/<timestamp>/summary.json e index.html
```

Arquitetura, formato do relatório e opções: [comparator/README.md](comparator/README.md).

## Notas sobre compatibilidade (jpackage + módulos)

O alvo `build-installer` usa `--add-modules java.base,java.xml,java.logging` para garantir que os módulos essenciais estejam disponíveis no runtime empacotado.

Se você adicionar bibliotecas/recursos que dependam de outros módulos (ex.: `java.sql`, `java.desktop`), inclua-os também em `--add-modules` no `Makefile`.

## Comandos úteis

```bash
make clean
```
