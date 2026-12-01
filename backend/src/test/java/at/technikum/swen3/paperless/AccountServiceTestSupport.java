package at.technikum.swen3.paperless;

import at.technikum.swen3.paperless.auth.LibraryUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

abstract class AccountServiceTestSupport {
    @BeforeEach
    void useTestAccount() {
        authenticate(new LibraryUser(1, "reviewer", ""));
    }

    static void authenticate(LibraryUser user) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
    }

    @AfterEach
    void clearAccount() {
        SecurityContextHolder.clearContext();
    }
}
