package com.i4u.synthi_ai.sanus.commons.config;

import com.i4u.synthi_ai.sanus.commons.config.ConfigStore.Change;
import com.i4u.synthi_ai.sanus.commons.config.ConfigStore.Level;
import com.i4u.synthi_ai.sanus.commons.config.ConfigStore.Version;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.i4u.synthi_ai.sanus.commons.security.Actor;
import com.i4u.synthi_ai.sanus.commons.security.JwtActors;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.require;

/** Configuration administration. A tenant role only sees and changes its own tenant. */
@RestController
@RequestMapping("/api/v1/configurations")
public class ConfigController {

    private final ConfigStore store;
    private final Set<String> adminRoles;
    private final Set<String> tenantRoles;

    public ConfigController(ConfigStore store, Set<String> adminRoles, Set<String> tenantRoles) {
        this.store = store;
        this.adminRoles = adminRoles;
        this.tenantRoles = tenantRoles;
    }

    public record PreviewRequest(Change change, String country, String tenant, String entity) {
    }

    public record RestoreRequest(Level level, String target, int version, int expectedVersion, String reason) {
    }

    @GetMapping
    List<String> types(@AuthenticationPrincipal Jwt jwt) {
        Actor actor = JwtActors.from(jwt, null);
        require(actor.hasAny(adminRoles) || actor.hasAny(tenantRoles), Kind.FORBIDDEN, "Access denied");
        return store.types().stream().map(ConfigType::name).toList();
    }

    /** Result in force, all levels merged. */
    @GetMapping("/{type}")
    Object current(@PathVariable String type, @RequestParam(required = false) String country, @RequestParam(required = false) String tenant,
                   @RequestParam(required = false) String entity, @AuthenticationPrincipal Jwt jwt) {
        Place place = place(country, tenant, entity);
        allowed(JwtActors.from(jwt, null), place);
        return store.read(type, place);
    }

    @GetMapping("/{type}/versions")
    List<Version> history(@PathVariable String type, @RequestParam Level level, @RequestParam(defaultValue = "") String target, @AuthenticationPrincipal Jwt jwt) {
        allowed(JwtActors.from(jwt, null), owner(level, target));
        return store.history(type, level, target);
    }

    @PostMapping("/{type}/preview")
    Object preview(@PathVariable String type, @RequestBody PreviewRequest request, @AuthenticationPrincipal Jwt jwt) {
        Actor actor = JwtActors.from(jwt, null);
        require(request.change() != null, Kind.UNPROCESSABLE, "Missing change");
        allowed(actor, owner(request.change().level(), request.change().target()));
        Place place = place(request.country(), request.tenant(), request.entity());
        allowed(actor, place);
        Object result = store.preview(type, request.change(), place);
        return result instanceof Previewable p ? p.preview() : result;
    }

    @PostMapping("/{type}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    Version publish(@PathVariable String type, @RequestBody Change change, @RequestHeader(name = JwtActors.CORRELATION_HEADER, required = false) String correlation,
                    @AuthenticationPrincipal Jwt jwt) {
        Actor actor = JwtActors.from(jwt, correlation);
        allowed(actor, owner(change.level(), change.target()));
        return store.publish(type, change, actor);
    }

    @PostMapping("/{type}/restore")
    @ResponseStatus(HttpStatus.CREATED)
    Version restore(@PathVariable String type, @RequestBody RestoreRequest r, @AuthenticationPrincipal Jwt jwt) {
        Actor actor = JwtActors.from(jwt, null);
        allowed(actor, owner(r.level(), r.target()));
        return store.restore(type, r.level(), r.target(), r.version(), r.expectedVersion(), r.reason(), actor);
    }

    private void allowed(Actor actor, Place place) {
        boolean own = place.tenant() != null && place.tenant().equals(actor.tenantId()) && store.countryOf(place).equals(store.countryOf(Place.of(actor)));
        require(actor.hasAny(adminRoles) || own && actor.hasAny(tenantRoles), Kind.FORBIDDEN, "Access denied");
    }

    private static Place owner(Level level, String target) {
        String[] path = target == null || level != Level.TENANT && level != Level.ENTITY ? new String[0] : target.split("/");
        return path.length < 2 ? Place.COMMON : new Place(path[0], path[1], null);
    }

    private static Place place(String country, String tenant, String entity) {
        require(entity == null || tenant != null, Kind.UNPROCESSABLE, "An entity belongs to a tenant");
        return new Place(country, tenant, entity);
    }
}
