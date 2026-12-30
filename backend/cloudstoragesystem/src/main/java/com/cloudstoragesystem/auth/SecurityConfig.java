package com.cloudstoragesystem.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;

import com.cloudstoragesystem.data.UserAccount;
import com.cloudstoragesystem.data.UserRepository;

import jakarta.servlet.DispatcherType;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .authorizeHttpRequests(requests -> requests
                // Lets error responses through with their real status instead of turning them into 401.
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.POST, "/auth/signup").permitAll()
                .anyRequest().authenticated())
            // The frontend sends the XSRF-TOKEN cookie back in the X-XSRF-TOKEN header.
            .csrf(csrf -> csrf.spa())
            .addFilterBefore(new LoginLimitFilter(), UsernamePasswordAuthenticationFilter.class)
            // Answers with status codes rather than redirects, because the frontend shows the pages.
            .formLogin(login -> login
                .loginProcessingUrl("/auth/login")
                .usernameParameter("email")
                .successHandler((request, response, user) -> response.setStatus(HttpStatus.NO_CONTENT.value()))
                .failureHandler((request, response, error) -> response.setStatus(HttpStatus.UNAUTHORIZED.value())))
            .logout(logout -> logout
                .logoutUrl("/auth/logout")
                .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));
        return http.build();
    }

    @Bean
    UserDetailsService userDetailsService(UserRepository users) {
        return email -> users.findByEmail(UserAccount.normalizeEmail(email))
            .map(CurrentUser::new)
            .orElseThrow(() -> new UsernameNotFoundException("Unknown email"));
    }

    // Hashes with bcrypt.
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
