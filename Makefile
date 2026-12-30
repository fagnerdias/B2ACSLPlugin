.PHONY: build-jar build-native build-installer clean run build-rules lib-manifest check-lemmas compare gui

APP_NAME ?= B2ACSLExec
MAIN_CLASS ?= com.example.Main
# Mock: true=simula Frama-C, false=executa Frama-C real (ex.: make build-jar MOCK=false)
MOCK ?= false

MVN ?= mvn
TARGET_DIR := target
# Saída persistente dos .acsl gerados por `make run`
ACSL_OUT := $(TARGET_DIR)/b2acsl-acsl

# Maven Shade gera: target/<artifactId>-<version>-all.jar
# Projeto em multi-módulo (core/translate/frama-c/cli): o uber-JAR/binário nativo final é
# produzido pelo módulo "cli" (artifactId "xml-reader", mantido de propósito), cujo <build>
# redireciona a saída para o "target/" da raiz — "-pl cli" escopa a leitura de artifactId/version
# a esse módulo em vez do agregador (pom "b2acsl-parent").
VERSION := $(shell $(MVN) -q -DforceStdout -pl cli help:evaluate -Dexpression=project.version)
ARTIFACT_ID := $(shell $(MVN) -q -DforceStdout -pl cli help:evaluate -Dexpression=project.artifactId)
UBER_JAR := $(TARGET_DIR)/$(ARTIFACT_ID)-$(VERSION)-all.jar
# FramaCRunner (-acsl-import, pos-processamento e -wp) como biblioteca; o B2ACSLRules usa uma copia
FRAMAC_JAR := frama-c/target/b2acsl-frama-c-$(VERSION)-all.jar

OS := $(shell uname -s)

build-jar:
	$(MVN) -q -DskipTests -Db2acsl.mock=$(MOCK) package
	@echo "Uber-JARs gerados (mock=$(MOCK)):"
	@echo "  Plugin (CLI):           $(UBER_JAR)"
	@echo "  GUI (wizard WP):        $(GUI_JAR)"
	@echo "  Comparador:             $(COMPARATOR_JAR)"
	@echo "  Frama-C (biblioteca):   $(FRAMAC_JAR)"

build-native:
	# Requer GraalVM + native-image instalados e JAVA_HOME apontando para GraalVM
	$(MVN) -q -DskipTests -Db2acsl.mock=$(MOCK) -Pnative package
	@echo "Binário nativo (Linux/macOS) geralmente em: $(TARGET_DIR)/$(ARTIFACT_ID)"
	@echo "Binário nativo (Windows) geralmente em: $(TARGET_DIR)/$(ARTIFACT_ID).exe"
	@echo "mock=$(MOCK)"

build-installer: build-jar
	@mkdir -p $(TARGET_DIR)/jpackage-input $(TARGET_DIR)/installer
	@cp -f "$(UBER_JAR)" "$(TARGET_DIR)/jpackage-input/"
	@echo "Gerando instalador com jpackage..."
ifeq ($(OS),Linux)
	# Para gerar .deb, você precisa das ferramentas do sistema (dpkg-deb etc.)
	jpackage \
		--type deb \
		--dest "$(TARGET_DIR)/installer" \
		--name "$(APP_NAME)" \
		--input "$(TARGET_DIR)/jpackage-input" \
		--main-jar "$(notdir $(UBER_JAR))" \
		--main-class "$(MAIN_CLASS)" \
		--app-version "$(VERSION)" \
		--add-modules java.base,java.xml,java.logging
	@echo "Installer (.deb) em: $(TARGET_DIR)/installer"
else ifeq ($(OS),Darwin)
	jpackage \
		--type dmg \
		--dest "$(TARGET_DIR)/installer" \
		--name "$(APP_NAME)" \
		--input "$(TARGET_DIR)/jpackage-input" \
		--main-jar "$(notdir $(UBER_JAR))" \
		--main-class "$(MAIN_CLASS)" \
		--app-version "$(VERSION)" \
		--add-modules java.base,java.xml,java.logging
	@echo "Installer (.dmg) em: $(TARGET_DIR)/installer"
else
	# Windows (MSI/EXE) depende do WiX Toolset (MSI) ou do gerador EXE disponível no ambiente.
	jpackage \
		--type exe \
		--dest "$(TARGET_DIR)/installer" \
		--name "$(APP_NAME)" \
		--input "$(TARGET_DIR)/jpackage-input" \
		--main-jar "$(notdir $(UBER_JAR))" \
		--main-class "$(MAIN_CLASS)" \
		--app-version "$(VERSION)" \
		--add-modules java.base,java.xml,java.logging
	@echo "Installer (.exe) em: $(TARGET_DIR)/installer"
endif

clean:
	$(MVN) -q clean
	@rm -rf "$(TARGET_DIR)/jpackage-input" "$(TARGET_DIR)/installer"

run: build-jar
	@mkdir -p "$(ACSL_OUT)"
	java -Db2acsl.mock=$(MOCK) -Db2acsl.keepAcsl="$(ACSL_OUT)" -jar "$(UBER_JAR)"

# B2ACSLRules (git submodule rules/): rebuilds rules/dist/b2acsl.jar with its own Makefile, which
# needs the Eclipse ATL/EMF jars (ECLIPSE_PLUGINS, default ~/.p2/pool/plugins). -B because a fresh
# clone gives the committed jar the same mtime as its sources; the committed .asm files are kept.
build-rules:
	$(MAKE) -C rules -B -o transformations/BXML2ACSL.asm -o transformations/ACSL2Text.asm -o transformations/LibManifest.asm jar

# Manifesto da B2ACSLLib (com.example.acsl.LibManifest): cada declaração com tipos, arquivo, bloco
# axiomatic e as declarações que usa, resolvidas por tipo. Regravar depois de mudar a biblioteca;
# o LibManifestTest falha quando o manifesto gravado não bate com ela. Também grava, no B2ACSLRules
# (RULES_DIR), transformations/LibManifest.atl e tools/src/b2acsl/LibGrafo.java (LibManifestRules).
LIB_DIR := translate/src/main/resources/lib/B2ACSLLib
RULES_DIR ?= rules
lib-manifest:
	$(MVN) -q -DskipTests -pl cli -am package
	java -cp "$(UBER_JAR)" com.example.acsl.LibManifest "$(LIB_DIR)" translate/src/main/resources/b2acsl/lib_manifest.json
	java -cp "$(UBER_JAR)" com.example.bxml.LibManifestRules "$(LIB_DIR)" "$(RULES_DIR)"

# Prova com o WP os `lemma` de B2ACSLLib/lemmas.acsl (com.example.LemmaLibraryCheck): nos projetos eles
# sao hipoteses, e o -wp-fct nao os prova. Os `admit lemma` nao entram nem como hipotese. Falha se algum
# lema ficar sem prova. Rodar depois de mudar a biblioteca.
LEMMAS_WP_ARGS ?= -wp-prover CVC5,Alt-Ergo -wp-timeout 10 -wp-par 4 -wp-cache none
LEMMAS_DIR ?= frama-c/target/check-lemmas
check-lemmas:
	$(MVN) -q -DskipTests -pl frama-c -am package
	java -cp "$(FRAMAC_JAR)" com.example.LemmaLibraryCheck "$(LEMMAS_DIR)" $(LEMMAS_WP_ARGS)

# B2ACSLPlugin x B2ACSLRules comparison (comparator/README.md), e.g.:
#   make compare COMPARE_ARGS="--example AddRunner"
#   make compare COMPARE_ARGS="--all --timeout 10"
COMPARATOR_JAR := comparator/target/b2acsl-comparator-$(VERSION)-all.jar
COMPARE_ARGS ?= --all

compare:
	@test -f "$(COMPARATOR_JAR)" || $(MVN) -q -DskipTests package
	java -jar "$(COMPARATOR_JAR)" $(COMPARE_ARGS)

# Wizard Swing (gui/): Plugin, ATL Rules ou ambos + Frama-C WP + relatorio/comparacao. Como a
# pipeline, recebe o projeto por argumento (a pasta do projeto ou a sua bdp/), ex.:
#   make gui PROJECT=examples/AddRunner
#   make gui PROJECT=examples/AddRunner/bdp GUI_ARGS="-Db2acsl.gui.rulesJar=/outro/b2acsl.jar"
GUI_JAR := gui/target/b2acsl-gui-$(VERSION)-all.jar
GUI_ARGS ?=
PROJECT ?=

gui:
	@test -f "$(GUI_JAR)" || $(MVN) -q -DskipTests package
	java $(GUI_ARGS) -jar "$(GUI_JAR)" $(PROJECT)
