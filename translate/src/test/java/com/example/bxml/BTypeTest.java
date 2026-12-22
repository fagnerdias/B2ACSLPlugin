package com.example.bxml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BinaryOperator;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * {@link BType} e {@link AcslTypes}: o tipo B pela árvore de {@code <TypeInfos>}, sem achatar o
 * produto ({@code (A*B)*C} ≠ {@code A*(B*C)}) nem cortar um {@code POW} dentro dele.
 */
class BTypeTest {

    private static final String NS = "https://www.atelierb.eu/Formats/bxml";

    private static Element parse(String xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder()
                .parse(new InputSource(new ByteArrayInputStream(
                        ("<Type xmlns='" + NS + "'>" + xml + "</Type>").getBytes(StandardCharsets.UTF_8))))
                .getDocumentElement();
    }

    private static BType type(String xml) throws Exception {
        return BType.parse(BxmlDomUtils.firstNonAttrElementChild(parse(xml)));
    }

    private static String id(String v) {
        return "<Id value='" + v + "'/>";
    }

    private static String pow(String x) {
        return "<Unary_Exp op='POW'>" + x + "</Unary_Exp>";
    }

    private static String times(String a, String b) {
        return "<Binary_Exp op='*'>" + a + b + "</Binary_Exp>";
    }

    /** Registra o par como o TupleCodomainTypeRegistry: devolve o nome achatado. */
    private static final class Registrar implements BinaryOperator<String> {
        final List<String> registered = new ArrayList<>();

        @Override
        public String apply(String dom, String cod) {
            registered.add(dom + " | " + cod);
            return BxmlTypeRegistry.flattenGenericTypeExprToIdentifier("Relation<" + dom + ", " + cod + ">");
        }
    }

    @Test
    void functionIntoARelationKeepsThePowInsideTheProduct() throws Exception {
        // A --> POW(B*C): antes o split("*") de "INTEGER*POW(INTEGER*INTEGER)" cortava o POW
        BType t = type(pow(times(id("INTEGER"), pow(times(id("INTEGER"), id("INTEGER"))))));
        assertEquals("POW(INTEGER*POW(INTEGER*INTEGER))", t.raw());
        Registrar r = new Registrar();
        assertEquals("Relation<integer,Set<Tuple<integer,integer> > >", AcslTypes.logicType(t, r));
        assertEquals(List.of(), r.registered);
    }

    @Test
    void leftAndRightNestedProductsAreDifferentTypes() throws Exception {
        BType left = type(times(times(id("INTEGER"), id("INTEGER")), id("BOOL")));
        BType right = type(times(id("INTEGER"), times(id("INTEGER"), id("BOOL"))));
        assertEquals("(INTEGER*INTEGER)*BOOL", left.raw());
        assertEquals("INTEGER*INTEGER*BOOL", right.raw());
        Registrar r = new Registrar();
        assertEquals("Tuple<Tuple<integer, integer>, boolean>", AcslTypes.logicType(left, r));
        assertEquals("Tuple<integer, Tuple<integer, boolean> >", AcslTypes.logicType(right, r));
        // dentro de POW, as duas relações têm domínio e codomínio trocados de forma
        assertEquals("Relation<Tuple<integer,integer>,boolean>", AcslTypes.logicType(new BType.Pow(left), r));
        assertEquals("Relation<integer,Tuple<integer,boolean> >", AcslTypes.logicType(new BType.Pow(right), r));
        assertEquals(List.of(), r.registered);
    }

    @Test
    void productOfProductsKeepsBothSides() throws Exception {
        // damas: (INTEGER*INTEGER)*(INTEGER*INTEGER) era Tuple<Tuple<integer, integer>, integer>
        BType t = type(times(times(id("INTEGER"), id("INTEGER")), times(id("INTEGER"), id("INTEGER"))));
        assertEquals("Tuple<Tuple<integer, integer>, Tuple<integer, integer> >", AcslTypes.logicType(t, new Registrar()));
    }

    @Test
    void everyRelationIsTheGenericInstantiation() throws Exception {
        Registrar r = new Registrar();
        assertEquals("Relation<integer,integer>", AcslTypes.logicType(type(pow(times(id("INTEGER"), id("COR")))), r));
        assertEquals("Relation<integer,boolean>", AcslTypes.logicType(type(pow(times(id("INTEGER"), id("BOOL")))), r));
        assertEquals("Relation<boolean,boolean>", AcslTypes.logicType(type(pow(times(id("BOOL"), id("BOOL")))), r));
        assertEquals("Set<Set<integer> >", AcslTypes.logicType(type(pow(pow(id("INTEGER")))), r));
        // tabela 2D (common_subsequence: (0..R)*(0..C) --> NAT): genérica, sem alias por máquina
        assertEquals("Relation<Tuple<integer,integer>,integer>",
                AcslTypes.logicType(type(pow(times(times(id("INTEGER"), id("INTEGER")), id("INTEGER")))), r));
        assertEquals(List.of(), r.registered);
    }

    @Test
    void structKeepsItsFieldsAndIsTheMirrorSentinel() throws Exception {
        BType t = type("<Struct><Record_Item label='fld1'>" + id("INTEGER") + "</Record_Item>"
                + "<Record_Item label='fld2'>" + id("BOOL") + "</Record_Item></Struct>");
        BType.Struct s = assertInstanceOf(BType.Struct.class, t);
        assertEquals(List.of(new BType.Field("fld1", BType.INTEGER), new BType.Field("fld2", BType.BOOL)), s.fields());
        assertEquals("STRUCT", t.raw());
        assertEquals("struct", AcslTypes.logicType(t, new Registrar()));
    }

    @Test
    void emptySetWitnessFollowsTheTree() throws Exception {
        BType t = type(times(times(id("PLAYER"), id("INTEGER")), pow(id("ISLAND"))));
        assertEquals("cartesian_product(cartesian_product(M_PLAYER, INT), singleton(ISLAND))",
                AcslTypes.witness(t, Map.of("PLAYER", "M_PLAYER")));
    }

    @Test
    void unknownShapeWarnsInsteadOfDefaultingToInteger() throws Exception {
        TranslationWarnings.reset();
        String out = AcslTypes.logicType(type(id("STRING")), new Registrar());
        assertTrue(Unsupported.in(out), out);
        assertTrue(TranslationWarnings.all().stream().anyMatch(w -> w.contains("STRING")), TranslationWarnings.all().toString());
    }
}
