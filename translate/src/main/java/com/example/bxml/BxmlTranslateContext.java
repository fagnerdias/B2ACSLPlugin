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
        Map<String, NameKind> nameKinds,
        Set<String> seenGlobalLogicNames,
        Map<String, BxmlOperationsTranslator.ArrayFunctionParamInfo> arrayParams,
        HelperBuilder.Renames renames) {

    /**
     * Tipo de um nome de {@link #variableLogicTypes()} (eixo E6c): constante (global lógico também
     * dentro de um helper), variável de estado ou ligador local (ambos parâmetros de um helper).
     */
    public enum NameKind { CONSTANT, STATE, LOCAL }

    public BxmlTranslateContext {
        annotationScope = annotationScope == null ? BxmlAnnotationScope.CONTRACT : annotationScope;
        nameKinds = nameKinds == null ? Map.of() : nameKinds;
        seenGlobalLogicNames = seenGlobalLogicNames == null ? Set.of() : seenGlobalLogicNames;
        arrayParams = arrayParams == null ? Map.of() : arrayParams;
        renames = renames == null ? HelperBuilder.Renames.NONE : renames;
    }

    /** Tipo do nome {@code name}: o registado, senão {@link NameKind#CONSTANT}. */
    public NameKind kindOf(String name) {
        return nameKinds.getOrDefault(name, NameKind.CONSTANT);
    }

    /** As variáveis de estado ({@link NameKind#STATE}). */
    public Set<String> stateVariableNames() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        nameKinds.forEach((n, k) -> {
            if (k == NameKind.STATE) out.add(n);
        });
        return out;
    }

    /** Estado ou ligador local: dentro de um helper, um parâmetro com o mesmo nome B. */
    public boolean isHelperParameter(String name) {
        return kindOf(name) != NameKind.CONSTANT;
    }

    /**
     * Nome lógico do identificador B {@code bName} nesta máquina ({@link ProjectSymbolTable}, E5):
     * {@code <Dono>_v} quando outro símbolo distinto tem o mesmo nome. Num corpo de helper uma
     * variável de estado é parâmetro de mesmo nome B e fica como está.
     */
    public String logicalName(String bName) {
        if (annotationScope.inHelperBody() && isHelperParameter(bName)) return bName;
        return ProjectSymbolTable.logicalNameOrSelf(machineName, bName);
    }

    /** Argumentos de chamada de um helper com os parâmetros {@code names}, pelos nomes lógicos. */
    public String helperArgs(java.util.List<String> names) {
        java.util.List<String> out = new java.util.ArrayList<>(names.size());
        for (String n : names) {
            out.add(helperArg(n));
        }
        return String.join(", ", out);
    }

    /**
     * Argumento de chamada de um helper para o parâmetro {@code name}, pelo nome lógico; dentro do
     * corpo de outro helper, a variável ligada dele ou um parâmetro renomeado sai pelo novo nome
     * ({@link HelperBuilder.Renames}).
     */
    public String helperArg(String name) {
        String renamed = renames.byName(name);
        if (renamed != null) {
            return renamed;
        }
        return annotationScope.helperArg(name, this::argumentTerm);
    }

    /**
     * Termo lógico de {@code bName} como argumento fora de corpo de helper: o nome lógico, ou
     * {@code array_to_function_*((T*)(p), len)} quando é parâmetro de entrada array C da operação
     * ({@link #withArrayParams}), como o próprio {@code Id} sai em {@link BxmlExpressionToAcsl#translate}.
     */
    private String argumentTerm(String bName) {
        String name = logicalName(bName);
        BxmlOperationsTranslator.ArrayFunctionParamInfo array = arrayParams.get(bName);
        return array == null ? name : array.wrap(name);
    }

    /**
     * Retorna uma cópia com os nomes lógicos globais das máquinas vistas (constantes e conjuntos):
     * uma lambda os lê pelo nome global, sem recebê-los como parâmetro.
     */
    public BxmlTranslateContext withSeenGlobalLogicNames(Set<String> names) {
        return toBuilder().seenGlobalLogicNames(names == null ? Set.of() : Set.copyOf(names)).build();
    }

    /** Sem registo de lambdas/sigma/union-inter nem renomeação de enumerados. */
    public BxmlTranslateContext(
            BxmlTypeRegistry types,
            BxmlComprehensionRegistry comprehensions,
            Map<String, String> variableLogicTypes) {
        this(types, comprehensions, variableLogicTypes, null, Map.of(), Map.of(), Set.of(), Set.of(), "",
                Set.of(), Map.of(), Set.of(), null, null, Set.of(), BxmlAnnotationScope.CONTRACT, Map.of(), Set.of(), null, null);
    }

    public BxmlTranslateContext(BxmlTypeRegistry types, BxmlComprehensionRegistry comprehensions) {
        this(types, comprehensions, Map.of(), null, Map.of(), Map.of(), Set.of(), Set.of(), "", Set.of(),
                Map.of(), Set.of(), null, null, Set.of(), BxmlAnnotationScope.CONTRACT, Map.of(), Set.of(), null, null);
    }

    /** Retorna uma cópia deste contexto com o registo de lambdas substituído. */
    public BxmlTranslateContext withLambdaRegistry(LambdaFunctionRegistry registry) {
        return toBuilder().lambdaRegistry(registry).build();
    }

    /** Retorna uma cópia deste contexto com o registo de funções SIGMA/PI/MIN/MAX substituído. */
    public BxmlTranslateContext withSigmaRegistry(SigmaFunctionRegistry registry) {
        return toBuilder().sigmaRegistry(registry).build();
    }

    /** Retorna uma cópia deste contexto com o registo de funções UNION/INTER substituído. */
    public BxmlTranslateContext withUnionInterRegistry(UnionInterFunctionRegistry registry) {
        return toBuilder().unionInterRegistry(registry).build();
    }

    /** Retorna uma cópia deste contexto com o mapa de renomeação de valores enumerados substituído. */
    public BxmlTranslateContext withEnumRenames(Map<String, String> renames) {
        return toBuilder().enumValueRenames(renames == null ? Map.of() : renames).build();
    }

    /** Retorna uma cópia com renomeação de conjuntos enumerados (ex. {@code ALARM_STATUS} → {@code ctx__ALARM_STATUS}). */
    public BxmlTranslateContext withEnumeratedSetRenames(Map<String, String> renames) {
        return toBuilder().enumeratedSetRenames(renames == null ? Map.of() : renames).build();
    }

    /** Retorna uma cópia deste contexto com os nomes de conjuntos enumerados substituídos. */
    public BxmlTranslateContext withEnumeratedSetNames(Set<String> setNames) {
        return toBuilder().enumeratedSetNames(setNames == null ? Set.of() : setNames).build();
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
        return toBuilder().crossMachineVariableNames(names == null ? Set.of() : names).build();
    }

    /**
     * Retorna uma cópia deste contexto com o mapa de tipos {@code logic} das variáveis de máquinas
     * SEES/IMPORTS substituído — ao contrário de {@link #crossMachineVariableNames()} (só nomes,
     * usado para EXCLUIR da deteção de variável livre), este mapa serve para RESOLVER o tipo de uma
     * variável de outra máquina que precisa entrar como parâmetro TIPADO de uma função lógica gerada
     * (ex. {@code array: Function_int_int} como parâmetro de um {@code lambda_funcNN} recursivo).
     */
    public BxmlTranslateContext withCrossMachineVariableLogicTypes(Map<String, String> types0) {
        return toBuilder().crossMachineVariableLogicTypes(types0 == null ? Map.of() : types0).build();
    }

    /**
     * Retorna uma cópia deste contexto com os nomes de conjuntos declarados (deferred + enumerados)
     * substituídos — ver {@link BxmlSetsTranslator#declaredSetNames(Element)}. Normalmente já
     * populado por {@link #forMachine}/{@link #forMachineWithSharedComprehensions} a partir da
     * PRÓPRIA máquina; este wither serve para alargar a cobertura a máquinas SEES/IMPORTS, se algum
     * dia for preciso (não usado atualmente).
     */
    public BxmlTranslateContext withDeclaredSetNames(Set<String> setNames) {
        return toBuilder().declaredSetNames(setNames == null ? Set.of() : setNames).build();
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
        return toBuilder().deferredSetTypedParameterNames(names == null ? Set.of() : names).build();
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
        // as variáveis da cadeia de refinamento também são estado (ver helperGlobalLogicNames)
        return toBuilder().variableLogicTypes(merged).kinds(chainTypes.keySet(), NameKind.STATE).build();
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
        // ligador local: num helper é parâmetro, nunca um global lógico (helperGlobalLogicNames)
        return toBuilder().variableLogicTypes(merged).kinds(local.keySet(), NameKind.LOCAL).build();
    }

    /**
     * Cópia com os tipos de nome {@code kinds} ({@link #nameKinds()}) — usado por quem recria um
     * contexto a partir de {@link #variableLogicTypes()} (ex. o contexto do corpo de uma
     * compreensão), para que a mesma divisão constante × estado × local valha lá.
     */
    public BxmlTranslateContext withNameKinds(Map<String, NameKind> kinds) {
        return toBuilder().nameKinds(kinds == null ? Map.of() : kinds).build();
    }

    /** Cópia com as trocas de nome do corpo de helper ({@link HelperBuilder.Renames}, eixo E7a). */
    public BxmlTranslateContext withRenames(HelperBuilder.Renames r) {
        return toBuilder().renames(r).build();
    }

    /**
     * Cópia com os parâmetros de entrada que são arrays C ({@code p : D --> R} na pré-condição) da
     * operação: num termo lógico o {@code Id} deles sai {@code array_to_function_*((T*)(p), len)}
     * (eixo E6e), decidido no próprio {@code Id} ({@link BxmlExpressionToAcsl#translate}).
     */
    public BxmlTranslateContext withArrayParams(Map<String, BxmlOperationsTranslator.ArrayFunctionParamInfo> params) {
        return toBuilder().arrayParams(params == null ? Map.of() : params).build();
    }

    /**
     * Nomes de {@link #variableLogicTypes()} que são globais legítimos dentro de uma função lógica
     * ou axioma gerado: as constantes ({@link NameKind#CONSTANT}). Uma variável de estado e um
     * ligador local ficam de fora — um helper que os lê tem de os receber como parâmetro, senão o
     * axioma (sem rótulo) vale para todo estado de memória (estado), ou lê um nome sem ligação
     * (parâmetro {@code ss : seq(T)} de uma operação dentro de um SIGMA).
     */
    public Set<String> helperGlobalLogicNames() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String name : variableLogicTypes.keySet()) {
            if (kindOf(name) == NameKind.CONSTANT) out.add(name);
        }
        return out;
    }

    /** Retorna uma cópia deste contexto com o escopo de anotação substituído (ver {@link BxmlAnnotationScope}). */
    public BxmlTranslateContext withAnnotationScope(BxmlAnnotationScope scope) {
        return toBuilder().annotationScope(scope).build();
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
                        Set.of(), Map.of(), setNames, null, null, Set.of(), BxmlAnnotationScope.CONTRACT, Map.of(), Set.of(), null, null);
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
                kindsOf(variableTypes.keySet(), NameKind.STATE), Set.of(), null, null);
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
                        machineName, Set.of(), Map.of(), setNames, null, null, Set.of(), BxmlAnnotationScope.CONTRACT, Map.of(), Set.of(), null, null);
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
                            Map.of(), Set.of(), null, null);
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
                BxmlAnnotationScope.CONTRACT, kindsOf(stateNames, NameKind.STATE), Set.of(), null, null);
    }

    private static Map<String, NameKind> kindsOf(java.util.Collection<String> names, NameKind kind) {
        Map<String, NameKind> out = new LinkedHashMap<>();
        for (String n : names) out.put(n, kind);
        return out;
    }

    /** Cópia editável deste contexto: cada {@code with*} troca só os campos que lhe cabem. */
    public Builder toBuilder() {
        return new Builder(this);
    }

    /** Construtor de cópias de {@link BxmlTranslateContext}, campo a campo. */
    public static final class Builder {
        private BxmlTypeRegistry types;
        private BxmlComprehensionRegistry comprehensions;
        private Map<String, String> variableLogicTypes;
        private LambdaFunctionRegistry lambdaRegistry;
        private Map<String, String> enumValueRenames;
        private Map<String, String> enumeratedSetRenames;
        private Set<String> enumeratedSetNames;
        private Set<String> multiArgLambdaConstantNames;
        private String machineName;
        private Set<String> crossMachineVariableNames;
        private Map<String, String> crossMachineVariableLogicTypes;
        private Set<String> declaredSetNames;
        private SigmaFunctionRegistry sigmaRegistry;
        private UnionInterFunctionRegistry unionInterRegistry;
        private Set<String> deferredSetTypedParameterNames;
        private BxmlAnnotationScope annotationScope;
        private Map<String, NameKind> nameKinds;
        private Set<String> seenGlobalLogicNames;
        private Map<String, BxmlOperationsTranslator.ArrayFunctionParamInfo> arrayParams;
        private HelperBuilder.Renames renames;

        private Builder(BxmlTranslateContext c) {
            types = c.types;
            comprehensions = c.comprehensions;
            variableLogicTypes = c.variableLogicTypes;
            lambdaRegistry = c.lambdaRegistry;
            enumValueRenames = c.enumValueRenames;
            enumeratedSetRenames = c.enumeratedSetRenames;
            enumeratedSetNames = c.enumeratedSetNames;
            multiArgLambdaConstantNames = c.multiArgLambdaConstantNames;
            machineName = c.machineName;
            crossMachineVariableNames = c.crossMachineVariableNames;
            crossMachineVariableLogicTypes = c.crossMachineVariableLogicTypes;
            declaredSetNames = c.declaredSetNames;
            sigmaRegistry = c.sigmaRegistry;
            unionInterRegistry = c.unionInterRegistry;
            deferredSetTypedParameterNames = c.deferredSetTypedParameterNames;
            annotationScope = c.annotationScope;
            nameKinds = c.nameKinds;
            seenGlobalLogicNames = c.seenGlobalLogicNames;
            arrayParams = c.arrayParams;
            renames = c.renames;
        }

        public Builder variableLogicTypes(Map<String, String> v) { variableLogicTypes = v; return this; }
        public Builder lambdaRegistry(LambdaFunctionRegistry v) { lambdaRegistry = v; return this; }
        public Builder enumValueRenames(Map<String, String> v) { enumValueRenames = v; return this; }
        public Builder enumeratedSetRenames(Map<String, String> v) { enumeratedSetRenames = v; return this; }
        public Builder enumeratedSetNames(Set<String> v) { enumeratedSetNames = v; return this; }
        public Builder crossMachineVariableNames(Set<String> v) { crossMachineVariableNames = v; return this; }
        public Builder crossMachineVariableLogicTypes(Map<String, String> v) { crossMachineVariableLogicTypes = v; return this; }
        public Builder declaredSetNames(Set<String> v) { declaredSetNames = v; return this; }
        public Builder sigmaRegistry(SigmaFunctionRegistry v) { sigmaRegistry = v; return this; }
        public Builder unionInterRegistry(UnionInterFunctionRegistry v) { unionInterRegistry = v; return this; }
        public Builder deferredSetTypedParameterNames(Set<String> v) { deferredSetTypedParameterNames = v; return this; }
        public Builder annotationScope(BxmlAnnotationScope v) { annotationScope = v; return this; }
        public Builder nameKinds(Map<String, NameKind> v) { nameKinds = v; return this; }
        public Builder seenGlobalLogicNames(Set<String> v) { seenGlobalLogicNames = v; return this; }
        public Builder arrayParams(Map<String, BxmlOperationsTranslator.ArrayFunctionParamInfo> v) { arrayParams = v; return this; }
        public Builder renames(HelperBuilder.Renames v) { renames = v; return this; }

        /** Os nomes {@code names} passam a ter o tipo {@code kind}; os outros ficam como estão. */
        public Builder kinds(java.util.Collection<String> names, NameKind kind) {
            Map<String, NameKind> merged = new LinkedHashMap<>(nameKinds);
            for (String n : names) merged.put(n, kind);
            nameKinds = merged;
            return this;
        }

        public BxmlTranslateContext build() {
            return new BxmlTranslateContext(
                    types, comprehensions, variableLogicTypes, lambdaRegistry, enumValueRenames,
                    enumeratedSetRenames, enumeratedSetNames, multiArgLambdaConstantNames, machineName,
                    crossMachineVariableNames, crossMachineVariableLogicTypes, declaredSetNames, sigmaRegistry,
                    unionInterRegistry, deferredSetTypedParameterNames, annotationScope, nameKinds,
                    seenGlobalLogicNames, arrayParams, renames);
        }
    }
}
