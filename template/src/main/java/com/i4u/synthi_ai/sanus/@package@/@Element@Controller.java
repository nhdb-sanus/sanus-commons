package com.i4u.synthi_ai.sanus.@package@;

import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.i4u.synthi_ai.sanus.commons.record.RecordStore.Revision;
import com.i4u.synthi_ai.sanus.commons.security.Actor;
import com.i4u.synthi_ai.sanus.commons.security.JwtActors;
import com.i4u.synthi_ai.sanus.@package@.@Element@Service.Creation;
import com.i4u.synthi_ai.sanus.@package@.@Element@Service.View;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.require;

@RestController
@RequestMapping("/api/v1/@path@")
class @Element@Controller {

    record Move(String event, String reason) {
    }

    private final @Element@Service service;

    @Element@Controller(@Element@Service service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<View> create(@RequestHeader("Idempotency-Key") String key, @RequestBody Creation request,
                                @RequestHeader(name = JwtActors.CORRELATION_HEADER, required = false) String correlation, @AuthenticationPrincipal Jwt jwt) {
        return answer(HttpStatus.CREATED, service.create(key, request, JwtActors.from(jwt, correlation)));
    }

    @GetMapping
    List<View> list(@RequestParam(required = false) String status, @RequestParam(required = false) UUID before, @RequestParam(defaultValue = "50") int limit, @AuthenticationPrincipal Jwt jwt) {
        return service.list(status, before, limit, JwtActors.from(jwt, null));
    }

    @GetMapping("/{id}")
    ResponseEntity<View> read(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return answer(HttpStatus.OK, service.read(id, JwtActors.from(jwt, null)));
    }

    @GetMapping("/{id}/history")
    List<Revision> history(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.history(id, JwtActors.from(jwt, null));
    }

    /** {@code If-Match}: the ETag received when reading. */
    @PostMapping("/{id}/transitions")
    ResponseEntity<View> fire(@PathVariable UUID id, @RequestHeader("If-Match") String etag, @RequestBody Move move,
                              @RequestHeader(name = JwtActors.CORRELATION_HEADER, required = false) String correlation, @AuthenticationPrincipal Jwt jwt) {
        require(etag.matches("\"\\d{1,9}\""), Kind.UNPROCESSABLE, "If-Match expected, for example \"3\"");
        Actor actor = JwtActors.from(jwt, correlation);
        return answer(HttpStatus.OK, service.fire(id, move.event(), Integer.parseInt(etag.substring(1, etag.length() - 1)), move.reason(), actor));
    }

    private static ResponseEntity<View> answer(HttpStatus status, View view) {
        return ResponseEntity.status(status).eTag(Integer.toString(view.revision())).body(view);
    }
}
