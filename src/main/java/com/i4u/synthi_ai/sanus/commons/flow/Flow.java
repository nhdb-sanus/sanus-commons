package com.i4u.synthi_ai.sanus.commons.flow;

import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.i4u.synthi_ai.sanus.commons.rule.Condition;
import com.i4u.synthi_ai.sanus.commons.security.Actor;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.require;

/** Lifecycle described in configuration: states, transitions, and who may fire them. */
public record Flow(String initial, Map<String, State> states, List<Transition> transitions) {

    public record State(Map<String, String> labels, boolean terminal) {

        public State {
            labels = labels == null ? Map.of() : labels;
        }
    }

    /**
     * @param roles        accepted roles; empty: any caller already authorised by the service
     * @param otherPerson  refused to the author of the previous step
     * @param when         condition on the record
     * @param whenMessage  explanation shown when the condition is not met
     * @param effects      names of effects the service runs, for example END_SESSIONS
     */
    public record Transition(String event, Set<String> from, String to, Set<String> roles, boolean reasonRequired, boolean otherPerson, Condition when,
                             String whenMessage, List<String> effects, Map<String, String> labels) {

        public Transition {
            from = from == null ? Set.of() : from;
            roles = roles == null ? Set.of() : roles;
            effects = effects == null ? List.of() : effects;
            labels = labels == null ? Map.of() : labels;
        }
    }

    /**
     * @param previousActor author of the step to check, when another person is required
     * @param facts         what conditions read
     */
    public record Attempt(Actor actor, String reason, String previousActor, Map<String, ?> facts) {
    }

    public Flow {
        states = states == null ? Map.of() : states;
        transitions = transitions == null ? List.of() : transitions;
        valid(states.containsKey(initial), "Unknown initial state: " + initial);
        Set<String> seen = new HashSet<>();
        for (Transition t : transitions) {
            valid(t.event() != null && !t.from().isEmpty() && states.containsKey(t.to()) && states.keySet().containsAll(t.from()), "Badly defined transition: " + t.event());
            for (String from : t.from()) {
                valid(!states.get(from).terminal(), "State " + from + " is terminal, " + t.event() + " cannot leave it");
                valid(seen.add(from + '\n' + t.event()), "Two transitions " + t.event() + " from " + from);
            }
        }
        Set<String> reached = new HashSet<>(Set.of(initial));
        boolean more = true;
        while (more) {
            more = false;
            for (Transition t : transitions) {
                more |= t.from().stream().anyMatch(reached::contains) && reached.add(t.to());
            }
        }
        valid(reached.containsAll(states.keySet()), "Unreachable states: " + states.keySet().stream().filter(s -> !reached.contains(s)).sorted().toList());
    }

    private static void valid(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }

    /** @return the transition to apply; refused otherwise */
    public Transition fire(String current, String event, Attempt attempt) {
        Transition t = transitions.stream().filter(x -> x.event().equals(event) && x.from().contains(current)).findFirst().orElse(null);
        require(t != null, Kind.CONFLICT, event + " is not possible in state " + current);
        Actor actor = attempt.actor();
        // A scheduled job has no role: only the service decides to run it.
        require(actor == Actor.SYSTEM || t.roles().isEmpty() || actor.hasAny(t.roles()), Kind.FORBIDDEN, "Access denied");
        require(!t.otherPerson() || attempt.previousActor() != null && !attempt.previousActor().equals(actor.id()), Kind.FORBIDDEN, "Another person must do this step");
        require(!t.reasonRequired() || attempt.reason() != null && !attempt.reason().isBlank(), Kind.UNPROCESSABLE, "Reason required");
        require(t.when() == null || t.when().test(attempt.facts() == null ? Map.of() : attempt.facts()), Kind.UNPROCESSABLE,
                t.whenMessage() == null ? "Conditions not met for " + event : t.whenMessage());
        return t;
    }

    /** What these roles may try from this state, so that a screen only shows useful buttons. */
    public List<String> events(String current, Actor actor) {
        return transitions.stream().filter(t -> t.from().contains(current) && (t.roles().isEmpty() || actor.hasAny(t.roles()))).map(Transition::event).toList();
    }
}
