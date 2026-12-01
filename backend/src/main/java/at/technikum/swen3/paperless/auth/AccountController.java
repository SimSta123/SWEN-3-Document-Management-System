package at.technikum.swen3.paperless.auth;

import java.security.Principal;
import java.util.Map;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth")
public class AccountController {
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;

    public AccountController(JdbcTemplate db, PasswordEncoder passwords) {
        this.db = db;
        this.passwords = passwords;
    }

    record Registration(@NotNull @Pattern(regexp = "[A-Za-z0-9._-]{3,64}") String username,
                        @NotNull @Size(min = 8, max = 128)
                        @Pattern(regexp = "(?s)(?=.*\\p{Ll})(?=.*\\p{Lu})(?=.*\\p{Nd}).*",
                                message = "must include a lowercase letter, an uppercase letter and a digit")
                        String password) {}

    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken csrf) {
        return Map.of("token", csrf.getToken());
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public void register(@Valid @RequestBody Registration registration) {
        db.update("INSERT INTO accounts (username, password_hash) VALUES (?, ?)",
                AccountSecurity.normalize(registration.username()), passwords.encode(registration.password()));
    }

    @GetMapping("/me")
    public Map<String, String> me(Principal principal) {
        return Map.of("username", principal.getName());
    }
}
