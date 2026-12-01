package at.technikum.swen3.paperless.auth;

import java.util.List;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;

public class LibraryUser extends User {
    private final long accountId;

    public LibraryUser(long accountId, String username, String passwordHash) {
        super(username, passwordHash, List.of());
        this.accountId = accountId;
    }

    public static long currentId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof LibraryUser user)) {
            throw new IllegalStateException("An authenticated library account is required");
        }
        return user.accountId;
    }
}
