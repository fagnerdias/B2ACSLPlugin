package com.example.bxml;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.w3c.dom.Element;

/**
 * Contexto compartilhado na tradução BXML → ACSL (tipos + índice de conjuntos em compreensão +
 * tipos {@code logic} das variáveis para igualdade conjunto vs escalar).
 */
public record BxmlTranslateContext(
        BxmlTypeRegistry types,
        BxmlComprehensionRegistry comprehensions,
        Map<String, String> variableLogicTypes,
        LambdaFunctionRegistry lambdaRegistry,
        Map<String, String> enumValueRenames,
        Map<String, String> enumeratedSetRenames,
        Set<String> enumeratedSetNames,
        Set<String> multiArgLambdaConstantNames,
        String machineName,
        Set<String> crossMachineVariableNames,
        Map<String, String> crossMachineVariableLogicTypes,
        Set<String> declaredSetNames,
        SigmaFunctionRegistry sigmaRegistry,
        UnionInterFunctionRegistry unionInterRegistry,
        Set<String> deferredSetTypedParameterNames,
        BxmlAnnotationScope annotationScope,
        Set<String> stateVariableNames,
        Set<String> seenGlobalLogicNames) {

    public BxmlTranslateContext {
        annotationScope = annotationScope == null ? BxmlAnnotationScope.CONTRACT : annotationScope;
        stateVariableNames = stateVariableNames == null ? Set.of() : stateVariableNames;
        seenGlobalLogicNames = seenGlobalLogicNames == null ? Set.of() : seenGlobalLogicNames;
    }

    /**
     * Nome lógico do identificador B {@code bName} nesta máquina ({@link ProjectSymbolTable}, E5):
     * {@code <Dono>_v} quando outro símbolo distinto tem o mesmo nome. Num corpo de helper uma
     * variável de estado é parâmetro de mesmo nome B e fica como está.
     */
    public String logicalName(String bName) {
        if (annotationScope.inHelperBody() && stateVariableNames.contains(bName)) return bName;
        return ProjectSymbolTable.logicalNameOrSelf(machineName, bName);
    }

    /** Argumentos de chamada de um helper com os parâmetros {@code names}, pelos nomes lógicos. */
    public String helperArgs(java.util.List<String> names) {
        return annotationScope.helperArgs(names, this::logicalName);
    }

    /** Argumento de chamada de um helper para o parâmetro {@code name}, pelo nome lógico. */
    public String helperArg(String name) {
        return annotationScope.helperArg(name, this::logicalName);
    }

    /**
     * Retorna uma cópia com os nomes lógicos globais das máquinas vistas (constantes e conjuntos):
     * uma lambda os lê pelo nome global, sem recebê-los como parâmetro.
     */
    public BxmlTranslateContext withSeenGlobalLogicNames(Set<String> names) {
        return new BxmlTranslateContext(
                types, comprehensions, variableLogicTypes, lambdaRegistry, enumValueRenames,
                enumeratedSetRenames, enumeratedSetNames, multiArgLambdaConstantNames, machineName,
                crossMachineVariableNames, crossMachineVariableLogicTypes, declaredSetNames, sigmaRegistry,
                unionInterRegistry, deferredSetTypedParameterNames, annotationScope, stateVariableNames,
                names == null ? Set.of() : Set.copyOf(names));
    }

    /** Sem registo de lambdas/sigma/union-inter nem renomeação de enumerados. */
    public BxmlTranslateContext(
            BxmlTypeRegistry types,
            BxmlComprehensionRegistry comprehensions,
            Map<String, String> variableLogicTypes) {
        this(types, comprehensions, variableLogicTypes, null, Map.of(), Map.of(), Set.of(), Set.of(), "",
                Set.of(), Map.of(), Set.of(), null, null, Set.of(), BxmlAnnotationScope.CONTRACT, Set.of(), Set.of());
    }

    public BxmlTranslateContext(BxmlTypeRegistry types, BxmlComprehensionRegistry comprehensions) {
        this(types, comprehensions, Map.of(), null, Map.of(), Map.of(), Set.of(), Set.of(), "", Set.of(),
                Map.of(), Set.of(), null, null, Set.of(), BxmlAnnotationScope.CONTRACT, Set.of(), Set.of());
    }

    /** Retorna uma cópia deste contexto com o registo de lambdas substituído. */
    public BxmlTranslateContext withLambdaRegistry(LambdaFunctionRegistry registry) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                registry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /** Retorna uma cópia deste contexto com o registo de funções SIGMA/PI/MIN/MAX substituído. */
    public BxmlTranslateContext withSigmaRegistry(SigmaFunctionRegistry registry) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                registry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /** Retorna uma cópia deste contexto com o registo de funções UNION/INTER substituído. */
    public BxmlTranslateContext withUnionInterRegistry(UnionInterFunctionRegistry registry) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                registry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /** Retorna uma cópia deste contexto com o mapa de renomeação de valores enumerados substituído. */
    public BxmlTranslateContext withEnumRenames(Map<String, String> renames) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                renames == null ? Map.of() : renames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /** Retorna uma cópia com renomeação de conjuntos enumerados (ex. {@code ALARM_STATUS} → {@code ctx__ALARM_STATUS}). */
    public BxmlTranslateContext withEnumeratedSetRenames(Map<String, String> renames) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                renames == null ? Map.of() : renames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /** Retorna uma cópia deste contexto com os nomes de conjuntos enumerados substituídos. */
    public BxmlTranslateContext withEnumeratedSetNames(Set<String> setNames) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                setNames == null ? Set.of() : setNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /**
     * Retorna uma cópia deste contexto com os nomes de variáveis de máquinas SEES/IMPORTS
     * (transitivo) substituídos — usado por {@link com.example.bxml.BxmlExpressionToAcsl} para não
     * tratar como "variável livre" (parâmetro extra) da função lógica gerada para {@code %} um
     * identificador que já é uma variável de estado de outra máquina visível (ex. {@code array} de
     * {@code VArray}, importada por {@code Fifo_i_2}) — {@link #variableLogicTypes()} só cobre as
     * variáveis da PRÓPRIA máquina sendo traduzida.
     */
    public BxmlTranslateContext withCrossMachineVariableNames(Set<String> names) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                names == null ? Set.of() : names,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /**
     * Retorna uma cópia deste contexto com o mapa de tipos {@code logic} das variáveis de máquinas
     * SEES/IMPORTS substituído — ao contrário de {@link #crossMachineVariableNames()} (só nomes,
     * usado para EXCLUIR da deteção de variável livre), este mapa serve para RESOLVER o tipo de uma
     * variável de outra máquina que precisa entrar como parâmetro TIPADO de uma função lógica gerada
     * (ex. {@code array: Function_int_int} como parâmetro de um {@code lambda_funcNN} recursivo).
     */
    public BxmlTranslateContext withCrossMachineVariableLogicTypes(Map<String, String> types0) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                types0 == null ? Map.of() : types0,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /**
     * Retorna uma cópia deste contexto com os nomes de conjuntos declarados (deferred + enumerados)
     * substituídos — ver {@link BxmlSetsTranslator#declaredSetNames(Element)}. Normalmente já
     * populado por {@link #forMachine}/{@link #forMachineWithSharedComprehensions} a partir da
     * PRÓPRIA máquina; este wither serve para alargar a cobertura a máquinas SEES/IMPORTS, se algum
     * dia for preciso (não usado atualmente).
     */
    public BxmlTranslateContext withDeclaredSetNames(Set<String> setNames) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                setNames == null ? Set.of() : setNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /**
     * Retorna uma cópia deste contexto com os nomes de PARÂMETROS DE OPERAÇÃO tipados por um
     * conjunto diferido/enumerado NA MÁQUINA ABSTRATA (ex. {@code "pp"} para
     * {@code AddPlayer(pp) = PRE pp:PLAYER & ... END}) substituídos — ver {@link
     * BxmlMachineVariables#deferredSetTypedOperationParameterNames}.
     *
     * <p>Necessário porque o {@code typref} de um parâmetro de operação, DENTRO do corpo/loop da
     * IMPLEMENTAÇÃO, pode legitimamente ter sido refinado pelo próprio AtelierB para {@code
     * INTEGER} (ex. usado em indexação de array) mesmo sendo {@code PLAYER} na assinatura
     * ABSTRATA — mas a assinatura C REAL gerada continua a usar o tipo enum (ex. {@code
     * RulerOfTheSeas__PLAYER pp}), então o cast {@code (integer)} continua a ser necessário sempre
     * que o parâmetro entra num slot ACSL genérico (ex. {@code couple<A,B>}). Sem este sinal
     * adicional, {@code BxmlExpressionToAcsl#translate}'s caso {@code "Id"} (que decide o cast só
     * pelo {@code typref} do nó) não tem como saber disto — dá "invalid cast from
     * Tuple&lt;EnumType,...&gt; to Tuple&lt;integer,...&gt;" (confirmado em
     * {@code AddPlayer}/{@code player_islands_i}).
     */
    public BxmlTranslateContext withDeferredSetTypedParameterNames(Set<String> names) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                names == null ? Set.of() : names,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /**
     * Cópia com os tipos da cadeia de refinamento ({@link BxmlMachineVariables#chainVariableLogicTypes})
     * mesclados em {@link #variableLogicTypes()}: o invariante de uma camada ({@code _r}, {@code _2r},
     * {@code _i}) vê o tipo de uma variável declarada noutra camada. Os tipos desta camada têm
     * prioridade, salvo os de variáveis que {@code ownMachineEl} declara sem as tipar no próprio
     * invariante ({@link BxmlMachineVariables#variablesTypedOnlyByTypref}): esses vêm da cadeia, que
     * os tem do invariante da camada que os tipa (sem isso, uma {@code \\list} redeclarada num
     * refinamento virava relação e {@code size}/{@code dom}/{@code ran} saíam trocados).
     */
    public BxmlTranslateContext withRefinementChainVariableLogicTypes(
            Map<String, String> chainTypes, Element ownMachineEl) {
        if (chainTypes == null || chainTypes.isEmpty()) return this;
        Set<String> typrefOnly =
                ownMachineEl == null
                        ? Set.of()
                        : BxmlMachineVariables.variablesTypedOnlyByTypref(ownMachineEl, types);
        Map<String, String> merged = new LinkedHashMap<>(chainTypes);
        for (Map.Entry<String, String> e : variableLogicTypes.entrySet()) {
            if (!(typrefOnly.contains(e.getKey()) && chainTypes.containsKey(e.getKey()))) {
                merged.put(e.getKey(), e.getValue());
            }
        }
        // as variáveis da cadeia de refinamento também são estado (ver stateVariableNames)
        java.util.LinkedHashSet<String> state = new java.util.LinkedHashSet<>(stateVariableNames);
        state.addAll(chainTypes.keySet());
        return new BxmlTranslateContext(
                types,
                comprehensions,
                merged,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                state,
                seenGlobalLogicNames);
    }

    /**
     * Cópia em que os ligadores de {@code names} tipados como sequência em {@code typingPred}
     * ({@code x : seq(T)}, ver {@link BxmlMachineVariables#sequenceTypedNames}) passam a ter o tipo
     * {@code \\list<T>} em {@link #variableLogicTypes()}, sobrepondo um nome externo homónimo (o
     * ligador esconde-o). É o que faz {@link BxmlOperandShapes} tratar um parâmetro, uma variável
     * de ANY ou de um ∀/∃ como lista — antes só as variáveis de estado o eram.
     */
    public BxmlTranslateContext withLocalSequenceTypes(Element typingPred, java.util.Collection<String> names) {
        Map<String, String> local = BxmlMachineVariables.sequenceTypedNames(typingPred, names, types);
        if (local.isEmpty()) return this;
        Map<String, String> merged = new LinkedHashMap<>(variableLogicTypes);
        merged.putAll(local);
        return new BxmlTranslateContext(
                types,
                comprehensions,
                merged,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /**
     * Cópia com {@link #stateVariableNames()} substituído — usado por quem recria um contexto a
     * partir de {@link #variableLogicTypes()} (ex. o contexto do corpo de uma compreensão), para que
     * a mesma divisão constante × variável de estado valha lá.
     */
    public BxmlTranslateContext withStateVariableNames(Set<String> names) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                annotationScope,
                names == null ? Set.of() : names,
                seenGlobalLogicNames);
    }

    /**
     * Nomes de {@link #variableLogicTypes()} que são globais legítimos dentro de uma função lógica
     * ou axioma gerado: as constantes. As variáveis de estado ({@link #stateVariableNames()}) ficam
     * de fora — um helper que lê estado tem de o receber como parâmetro, senão o axioma (sem rótulo)
     * vale para todo estado de memória e contradiz qualquer operação que mude essa variável.
     */
    public Set<String> helperGlobalLogicNames() {
        if (stateVariableNames.isEmpty()) return variableLogicTypes.keySet();
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>(variableLogicTypes.keySet());
        out.removeAll(stateVariableNames);
        return out;
    }

    /** Retorna uma cópia deste contexto com o escopo de anotação substituído (ver {@link BxmlAnnotationScope}). */
    public BxmlTranslateContext withAnnotationScope(BxmlAnnotationScope scope) {
        return new BxmlTranslateContext(
                types,
                comprehensions,
                variableLogicTypes,
                lambdaRegistry,
                enumValueRenames,
                enumeratedSetRenames,
                enumeratedSetNames,
                multiArgLambdaConstantNames,
                machineName,
                crossMachineVariableNames,
                crossMachineVariableLogicTypes,
                declaredSetNames,
                sigmaRegistry,
                unionInterRegistry,
                deferredSetTypedParameterNames,
                scope,
                stateVariableNames,
                seenGlobalLogicNames);
    }

    /**
     * Cópia para traduzir o corpo de uma função lógica ou axioma gerado (compreensão, SIGMA,
     * lambda, ...): sem saídas nem nomes de pré-estado, e {@code x$0} vira o parâmetro {@code x__0}.
     */
    public BxmlTranslateContext forHelperBody() {
        return withAnnotationScope(BxmlAnnotationScope.HELPER);
    }

    /** Cópia com o destino da cláusula trocado (ex. {@link BxmlAnnotationScope.Kind#LOOP}). */
    public BxmlTranslateContext withScopeKind(BxmlAnnotationScope.Kind kind) {
        return withAnnotationScope(annotationScope.withKind(kind));
    }

    /** Cópia em que os parâmetros de saída {@code names} são lidos como {@code *p}. */
    public BxmlTranslateContext withOutputParams(java.util.Collection<String> names) {
        return withAnnotationScope(
                annotationScope.withOutputParams(names == null ? Set.of() : new java.util.LinkedHashSet<>(names)));
    }

    /** Cópia em que {@code names} também são lidos no pré-estado, mesmo sem o sufixo {@code $0}. */
    public BxmlTranslateContext plusPreStateNames(Set<String> names) {
        return withAnnotationScope(annotationScope.plusPreStateNames(names));
    }

    private static String machineNameFrom(Element machineEl) {
        if (machineEl == null) {
            return "";
        }
        String name = machineEl.getAttribute("name");
        return name == null ? "" : name.trim();
    }

    public static BxmlTranslateContext forMachine(Element machineEl) {
        return forMachine(machineEl, Map.of());
    }

    /**
     * @param gluingSubstitutions ex.: {@code ran(numbers_s) → numbers} extraído dos invariantes (todas as máquinas)
     */
    public static BxmlTranslateContext forMachine(Element machineEl, Map<String, String> gluingSubstitutions) {
        BxmlTypeRegistry types = BxmlTypeRegistry.fromMachine(machineEl);
        BxmlComprehensionRegistry reg = BxmlComprehensionRegistry.fromMachine(machineEl);
        Map<String, String> gl = gluingSubstitutions == null ? Map.of() : gluingSubstitutions;
        reg.setGluingSubstitutions(gl);
        reg.assignDedupIndices();
        String machineName = machineNameFrom(machineEl);
        Set<String> setNames = BxmlSetsTranslator.declaredSetNames(machineEl);
        BxmlTranslateContext tmp =
                new BxmlTranslateContext(
                        types, reg, Map.of(), null, Map.of(), Map.of(), Set.of(), Set.of(), machineName,
                        Set.of(), Map.of(), setNames, null, null, Set.of(), BxmlAnnotationScope.CONTRACT, Set.of(), Set.of());
        LinkedHashMap<String, String> merged = new LinkedHashMap<>();
        merged.putAll(BxmlMachineVariables.inferConcreteConstantsLogicTypes(machineEl, types));
        merged.putAll(BxmlMachineVariables.inferAbstractConstantsLogicTypesFromProperties(machineEl, types));
        Map<String, String> variableTypes = BxmlMachineVariables.inferVariableLogicTypes(machineEl, tmp);
        merged.putAll(variableTypes);
        Set<String> lambdaConstantNames =
                BxmlConstantsAndProperties.collectLambdaDefsFromProperties(machineEl).keySet();
        return new BxmlTranslateContext(
                types, reg, merged, null, Map.of(), Map.of(), Set.of(), lambdaConstantNames, machineName,
                Set.of(), Map.of(), setNames, null, null, Set.of(), BxmlAnnotationScope.CONTRACT,
                new java.util.LinkedHashSet<>(variableTypes.keySet()), Set.of());
    }

    /**
     * Como {@link #forMachine(Element, Map)}, mas usa um registo de compreensões já construído (ex.
     * {@link BxmlComprehensionRegistry#fromMachineChain(java.util.List, Map)}) e indexado — não chama
     * {@link BxmlComprehensionRegistry#assignDedupIndices()} de novo.
     */
    public static BxmlTranslateContext forMachineWithSharedComprehensions(
            Element machineEl,
            BxmlComprehensionRegistry sharedComprehensions,
            Map<String, String> gluingSubstitutions) {
        return forMachineWithSharedComprehensions(
                machineEl, sharedComprehensions, gluingSubstitutions, null);
    }

    /**
     * Como {@link #forMachineWithSharedComprehensions(Element, BxmlComprehensionRegistry, Map)}, mas
     * para refinamentos/implementações fundidas: funde os tipos {@code logic} das variáveis inferidos
     * na máquina abstrata {@code abstractMachineElForSharedVariableTypes} (ex. {@code myseq} como
     * {@code \\list}) antes dos tipos da máquina concreta, para invariantes que referenciam estado
     * abstrato.
     */
    public static BxmlTranslateContext forMachineWithSharedComprehensions(
            Element machineEl,
            BxmlComprehensionRegistry sharedComprehensions,
            Map<String, String> gluingSubstitutions,
            Element abstractMachineElForSharedVariableTypes) {
        BxmlTypeRegistry types = BxmlTypeRegistry.fromMachine(machineEl);
        Map<String, String> gl = gluingSubstitutions == null ? Map.of() : gluingSubstitutions;
        sharedComprehensions.setGluingSubstitutions(gl);
        String machineName = machineNameFrom(machineEl);
        java.util.LinkedHashSet<String> setNames =
                new java.util.LinkedHashSet<>(BxmlSetsTranslator.declaredSetNames(machineEl));
        if (abstractMachineElForSharedVariableTypes != null) {
            setNames.addAll(BxmlSetsTranslator.declaredSetNames(abstractMachineElForSharedVariableTypes));
        }
        BxmlTranslateContext tmp =
                new BxmlTranslateContext(
                        types, sharedComprehensions, Map.of(), null, Map.of(), Map.of(), Set.of(), Set.of(),
                        machineName, Set.of(), Map.of(), setNames, null, null, Set.of(), BxmlAnnotationScope.CONTRACT, Set.of(), Set.of());
        LinkedHashMap<String, String> merged = new LinkedHashMap<>();
        merged.putAll(BxmlMachineVariables.inferConcreteConstantsLogicTypes(machineEl, types));
        merged.putAll(BxmlMachineVariables.inferAbstractConstantsLogicTypesFromProperties(machineEl, types));
        Set<String> lambdaConstantNames =
                new java.util.LinkedHashSet<>(
                        BxmlConstantsAndProperties.collectLambdaDefsFromProperties(machineEl).keySet());
        java.util.LinkedHashSet<String> stateNames = new java.util.LinkedHashSet<>();
        if (abstractMachineElForSharedVariableTypes != null) {
            BxmlTypeRegistry absTypes =
                    BxmlTypeRegistry.fromMachine(abstractMachineElForSharedVariableTypes);
            String absMachineName = machineNameFrom(abstractMachineElForSharedVariableTypes);
            BxmlTranslateContext tmpAbs =
                    new BxmlTranslateContext(
                            absTypes,
                            sharedComprehensions,
                            Map.of(),
                            null,
                            Map.of(),
                            Map.of(),
                            Set.of(),
                            Set.of(),
                            absMachineName,
                            Set.of(),
                            Map.of(),
                            setNames,
                            null,
                            null,
                            Set.of(),
                            BxmlAnnotationScope.CONTRACT,
                            Set.of(), Set.of());
            Map<String, String> absVariableTypes =
                    BxmlMachineVariables.inferVariableLogicTypes(
                            abstractMachineElForSharedVariableTypes, tmpAbs);
            merged.putAll(absVariableTypes);
            stateNames.addAll(absVariableTypes.keySet());
            lambdaConstantNames.addAll(
                    BxmlConstantsAndProperties.collectLambdaDefsFromProperties(
                            abstractMachineElForSharedVariableTypes).keySet());
        }
        Map<String, String> variableTypes = BxmlMachineVariables.inferVariableLogicTypes(machineEl, tmp);
        // Variável redeclarada sem tipo no próprio invariante (só typref, que não distingue \list
        // de relação): mantém o tipo da abstração, como withRefinementChainVariableLogicTypes faz
        // para a cadeia inteira (lunh Luhn_sum num : seq(DIGIT)).
        Set<String> typrefOnly =
                abstractMachineElForSharedVariableTypes == null
                        ? Set.of()
                        : BxmlMachineVariables.variablesTypedOnlyByTypref(machineEl, types);
        for (Map.Entry<String, String> e : variableTypes.entrySet()) {
            if (!(typrefOnly.contains(e.getKey()) && merged.containsKey(e.getKey()))) {
                merged.put(e.getKey(), e.getValue());
            }
        }
        stateNames.addAll(variableTypes.keySet());
        return new BxmlTranslateContext(
                types, sharedComprehensions, merged, null, Map.of(), Map.of(), Set.of(),
                lambdaConstantNames, machineName, Set.of(), Map.of(), setNames, null, null, Set.of(),
                BxmlAnnotationScope.CONTRACT, stateNames, Set.of());
    }
}
