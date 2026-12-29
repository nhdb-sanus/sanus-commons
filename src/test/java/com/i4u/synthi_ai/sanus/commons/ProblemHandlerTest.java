package com.i4u.synthi_ai.sanus.commons;

import com.i4u.synthi_ai.sanus.commons.web.ProblemHandler;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProblemHandlerTest {

    @RestController
    static class Broken {
        @GetMapping("/{how}")
        String fail(@PathVariable String how) {
            throw how.equals("transaction") ? new CannotCreateTransactionException("pool of db-1 is full") : new DataAccessResourceFailureException("db-1 is down");
        }
    }

    @Test
    void anUnavailableDatabaseInvitesToRetry() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new Broken()).setControllerAdvice(new ProblemHandler("sample")).build();
        for (String how : new String[]{"transaction", "resource"}) {
            mvc.perform(get("/" + how)).andExpect(status().is(HttpStatus.SERVICE_UNAVAILABLE.value())).andExpect(jsonPath("$.type").value("urn:sample:error:unavailable"))
                    .andExpect(jsonPath("$.detail").value("Temporarily unavailable: retry later"));
        }
    }
}
