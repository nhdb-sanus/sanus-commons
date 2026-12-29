package com.i4u.synthi_ai.sanus.commons;

import com.i4u.synthi_ai.sanus.commons.error.PlatformException;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.i4u.synthi_ai.sanus.commons.flow.Flow;
import com.i4u.synthi_ai.sanus.commons.flow.Flow.Attempt;
import com.i4u.synthi_ai.sanus.commons.flow.Flow.State;
import com.i4u.synthi_ai.sanus.commons.flow.Flow.Transition;
import com.i4u.synthi_ai.sanus.commons.rule.Condition;
import com.i4u.synthi_ai.sanus.commons.rule.Condition.Op;
import com.i4u.synthi_ai.sanus.commons.security.Actor;
import com.i4u.synthi_ai.sanus.commons.template.TextTemplate;
import com.i4u.synthi_ai.sanus.commons.template.TextTemplate.Format;
import com.i4u.synthi_ai.sanus.commons.template.TextTemplate.Text;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RulesTest {

    private static final Map<String, Object> FACTS = Map.of("person", Map.of("age", 40, "tags", List.of("A", "B"), "born", LocalDate.of(1986, 1, 2)));

    private static Condition is(String field, Op op, Object value) {
        return Condition.of(field, op, value);
    }

    @Test
    void comparesValues() {
        assertThat(is("person.age", Op.EQ, 40.0).test(FACTS)).isTrue();
        assertThat(is("person.age", Op.GTE, 41).test(FACTS)).isFalse();
        assertThat(is("person.tags", Op.CONTAINS, "B").test(FACTS)).isTrue();
        assertThat(is("person.born", Op.LT, "1990-01-01").test(FACTS)).isTrue();
        assertThat(is("person.age", Op.NOT_IN, List.of(1, 2)).test(FACTS)).isTrue();
    }

    @Test
    void missingDataNeverOpensARight() {
        Condition suspended = is("person.status", Op.EQ, "SUSPENDED");
        assertThat(is("person.status", Op.NE, "SUSPENDED").test(FACTS)).isFalse();
        assertThat(new Condition(null, null, suspended, null, null, null).test(FACTS)).isFalse();
        assertThat(new Condition(null, List.of(suspended, is("person.age", Op.EQ, 40)), null, null, null, null).test(FACTS)).isTrue();
        assertThat(is("person.status", Op.MISSING, null).test(FACTS)).isTrue();
    }

    @Test
    void refusesAmbiguousConditions() {
        assertThatThrownBy(() -> new Condition(List.of(), null, null, null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> is("a", Op.IN, "x")).hasMessageContaining("List");
        assertThatThrownBy(() -> is("a", Op.EQ, null)).hasMessageContaining("Value");
    }

    @Test
    void refusesAFlowWithADeadEnd() {
        var open = new State(null, false);
        assertThatThrownBy(() -> new Flow("A", Map.of("A", open, "B", open), List.of())).hasMessageContaining("Unreachable");
        assertThatThrownBy(() -> new Flow("A", Map.of("A", new State(null, true)), List.of(new Transition("X", Set.of("A"), "A", null, false, false, null, null, null, null))))
                .hasMessageContaining("terminal");
    }

    @Test
    void checksWhoMovesTheFlow() {
        var flow = new Flow("A", Map.of("A", new State(null, false), "B", new State(null, true)),
                List.of(new Transition("GO", Set.of("A"), "B", Set.of("BOSS"), true, true, null, null, List.of("NOTIFY"), null)));
        Actor boss = new Actor("u1", null, null, null, null, null, null, Set.of("BOSS"), null);
        Actor other = new Actor("u2", null, null, null, null, null, null, Set.of("NURSE"), null);
        assertThat(flow.fire("A", "GO", new Attempt(boss, "ok", "u2", null)).effects()).containsExactly("NOTIFY");
        refused(Kind.FORBIDDEN, () -> flow.fire("A", "GO", new Attempt(other, "ok", "u1", null)));
        refused(Kind.FORBIDDEN, () -> flow.fire("A", "GO", new Attempt(boss, "ok", "u1", null)));
        refused(Kind.FORBIDDEN, () -> flow.fire("A", "GO", new Attempt(boss, "ok", null, null)));
        refused(Kind.UNPROCESSABLE, () -> flow.fire("A", "GO", new Attempt(boss, " ", "u2", null)));
        refused(Kind.CONFLICT, () -> flow.fire("B", "GO", new Attempt(boss, "ok", "u2", null)));
        assertThat(flow.events("A", other)).isEmpty();
    }

    @Test
    void protectsValuesByFormat() {
        assertThat(template(Format.HTML).render("en", Map.of("x", "<b>&'")).body()).isEqualTo("&lt;b&gt;&amp;&#39;");
        assertThat(template(Format.CSV).render(null, Map.of("x", "=1+\"a\"")).body()).isEqualTo("\"'=1+\"\"a\"\"\"");
        assertThat(template(Format.TEXT).render("en-GB", Map.of("x", "$1{{x}}")).body()).isEqualTo("$1{{x}}");
    }

    @Test
    void refusesATextWithAnUnknownVariable() {
        assertThatThrownBy(() -> new TextTemplate(null, "en", Map.of("en", new Text(null, "{{y}}")), null, null)).hasMessageContaining("y");
        assertThatThrownBy(() -> new TextTemplate(null, "en", Map.of("en", new Text(null, "{{y")), null, null)).hasMessageContaining("braces");
    }

    private static TextTemplate template(Format format) {
        var field = new com.i4u.synthi_ai.sanus.commons.model.Attribute(null, null, null, null, true, false, null, null, null, null, null, null, false, null, null);
        return new TextTemplate(format, "en", Map.of("en", new Text(null, "{{x}}")), Map.of("x", field), null);
    }

    private static void refused(Kind kind, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(PlatformException.class, e -> assertThat(e.kind()).isEqualTo(kind));
    }
}
