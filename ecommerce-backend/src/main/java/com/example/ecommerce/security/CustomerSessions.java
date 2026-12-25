package com.example.ecommerce.security;

import com.example.ecommerce.dto.JwtResponse;
import com.example.ecommerce.security.jwt.JwtUtils;
import com.example.ecommerce.security.services.UserDetailsImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;

/** Opens a customer session without a password: quick sign-in (Google, OTP) and guest checkout. */
@Component
public class CustomerSessions {
    public static final long SESSION_MS = 30L * 24 * 60 * 60 * 1000;

    @Autowired
    private JwtUtils jwt;

    public JwtResponse open(UserDetailsImpl user) {
        if (user.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            throw new IllegalStateException("Admin accounts sign in with their password");
        }
        String token = jwt.generateJwtToken(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()), SESSION_MS);
        return new JwtResponse(token, user.getId(), user.getUsername(), user.getEmail(), user.getFirstName(), user.getLastName(),
                user.getAuthorities().stream().map(a -> a.getAuthority()).toList());
    }
}
