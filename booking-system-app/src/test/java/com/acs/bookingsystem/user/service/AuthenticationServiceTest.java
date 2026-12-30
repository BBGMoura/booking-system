package com.acs.bookingsystem.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.acs.bookingsystem.common.email.EmailService;
import com.acs.bookingsystem.common.exception.AuthorizationException;
import com.acs.bookingsystem.security.model.PasswordResetClaims;
import com.acs.bookingsystem.security.util.JwtUtil;
import com.acs.bookingsystem.security.util.PasswordUtil;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.enums.Role;
import com.acs.bookingsystem.user.request.AuthenticateRequest;
import com.acs.bookingsystem.user.request.RegisterRequest;
import com.acs.bookingsystem.user.request.UpdatePasswordRequest;
import com.acs.bookingsystem.user.response.AuthenticateResponse;
import com.acs.bookingsystem.user.response.RegisterResponse;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AuthenticationServiceTest {

  @Mock private AuthenticationManager authenticationManager;
  @Mock private UserService userService;
  @Mock private JwtUtil jwtUtil;
  @Mock private PasswordUtil passwordUtil;
  @Mock private EmailService emailService;

  @InjectMocks private AuthenticationService authenticationService;

  private final User user =
      User.builder()
          .uid(UUID.randomUUID())
          .email("test@example.com")
          .role(Role.ROLE_USER)
          .firstName("Test")
          .lastName("User")
          .phoneNumber("07123456789")
          .enabled(true)
          .locked(false)
          .build();

  // --- authenticate ---

  @Test
  void givenValidCredentials_whenAuthenticate_thenReturnsToken() {
    AuthenticateRequest request = new AuthenticateRequest("test@example.com", "Password1!");
    UserDetails principal = mock(UserDetails.class);
    Authentication auth = mock(Authentication.class);
    when(auth.getPrincipal()).thenReturn(principal);
    when(authenticationManager.authenticate(any())).thenReturn(auth);
    when(jwtUtil.generateToken(principal)).thenReturn("jwt-token");

    AuthenticateResponse response = authenticationService.authenticate(request);

    assertThat(response.token()).isEqualTo("jwt-token");
    verify(authenticationManager).authenticate(any(UsernamePasswordAuthenticationToken.class));
  }

  // --- register ---

  @Test
  void givenValidRequest_whenRegister_thenEncodesPasswordAndReturnsFullResponse() {
    RegisterRequest request =
        new RegisterRequest("Test", "User", "test@example.com", "07123456789", "Password1!");
    when(passwordUtil.encodePassword("Password1!")).thenReturn("encoded");
    when(userService.registerUser(request, "encoded")).thenReturn(user);
    when(jwtUtil.generateToken(user)).thenReturn("jwt-token");

    RegisterResponse response = authenticationService.register(request);

    assertThat(response.token()).isEqualTo("jwt-token");
    assertThat(response.email()).isEqualTo("test@example.com");
    assertThat(response.uid()).isEqualTo(user.getUid());
    verify(passwordUtil).encodePassword("Password1!");
  }

  // --- updatePassword ---

  @Test
  void givenPasswordProvided_whenUpdatePassword_thenEncodesAndUpdates() {
    UpdatePasswordRequest request = new UpdatePasswordRequest("NewPass1!");
    when(passwordUtil.encodePassword("NewPass1!")).thenReturn("encodedNew");
    when(userService.updatePassword(user, "encodedNew")).thenReturn(user);
    when(jwtUtil.generateToken(user)).thenReturn("new-token");

    AuthenticateResponse response = authenticationService.updatePassword(user, request);

    assertThat(response.token()).isEqualTo("new-token");
    verify(passwordUtil).encodePassword("NewPass1!");
  }

  // --- resetPassword ---

  @Test
  void givenConfiguredResetUrl_whenResetPassword_thenEmailLinkUsesIt() {
    ReflectionTestUtils.setField(
        authenticationService, "passwordResetUrl", "https://ui.example.com/reset-password");
    User userWithPassword =
        User.builder().email("test@example.com").firstName("Ana").password("$2a$10$hash").build();
    when(userService.findUserByEmail("test@example.com")).thenReturn(Optional.of(userWithPassword));
    when(jwtUtil.generatePasswordResetToken(eq("test@example.com"), anyString()))
        .thenReturn("reset-token");

    authenticationService.resetPassword("test@example.com");

    verify(emailService)
        .sendPasswordResetEmail(
            "test@example.com", "Ana", "https://ui.example.com/reset-password?token=reset-token");
  }

  @Test
  void givenKnownEmailWithPassword_whenResetPassword_thenGeneratesTokenAndEmailsLink() {
    User userWithPassword =
        User.builder()
            .email("test@example.com")
            .password("$2a$10$abcdefghijklmnopqrstuvuOPAhbjNTGDwNnYGmkHBDjhBpxQ7yy2")
            .build();
    when(userService.findUserByEmail("test@example.com")).thenReturn(Optional.of(userWithPassword));
    when(jwtUtil.generatePasswordResetToken(eq("test@example.com"), anyString()))
        .thenReturn("reset-token");

    authenticationService.resetPassword("test@example.com");

    verify(emailService)
        .sendPasswordResetEmail(eq("test@example.com"), any(), contains("reset-token"));
    verify(userService, never()).resetPassword(any(User.class), anyString());
  }

  @Test
  void givenUnknownEmail_whenResetPassword_thenDoesNothing() {
    when(userService.findUserByEmail("unknown@example.com")).thenReturn(Optional.empty());

    authenticationService.resetPassword("unknown@example.com");

    verify(emailService, never()).sendPasswordResetEmail(any(), any(), any());
    verify(jwtUtil, never()).generatePasswordResetToken(any(), any());
  }

  @Test
  void givenUserWithNoPassword_whenResetPassword_thenDoesNothing() {
    User uninvitedUser = User.builder().email("nopw@example.com").build();
    when(userService.findUserByEmail("nopw@example.com")).thenReturn(Optional.of(uninvitedUser));

    authenticationService.resetPassword("nopw@example.com");

    verify(emailService, never()).sendPasswordResetEmail(any(), any(), any());
  }

  // --- confirmPasswordReset ---

  @Test
  void givenValidToken_whenConfirmPasswordReset_thenSetsNewPassword() {
    String bcryptHash = "$2a$10$abcdefghijklmnopqrstuvuOPAhbjNTGDwNnYGmkHBDjhBpxQ7yy2";
    PasswordResetClaims claims = new PasswordResetClaims("test@example.com", bcryptHash);
    User userWithPassword = User.builder().email("test@example.com").password(bcryptHash).build();
    when(jwtUtil.extractPasswordResetClaims("valid-token")).thenReturn(claims);
    when(userService.findUserByEmail("test@example.com")).thenReturn(Optional.of(userWithPassword));
    when(passwordUtil.encodePassword("NewPass1!")).thenReturn("encodedNew");

    authenticationService.confirmPasswordReset("valid-token", "NewPass1!");

    verify(userService).resetPassword(userWithPassword, "encodedNew");
  }

  @Test
  void givenTokenWithStaleHash_whenConfirmPasswordReset_thenThrows() {
    PasswordResetClaims claims = new PasswordResetClaims("test@example.com", "$2a$10$oldhashvalue");
    User userWithPassword =
        User.builder()
            .email("test@example.com")
            .password("$2a$10$newhashafterpreviousreset")
            .build();
    when(jwtUtil.extractPasswordResetClaims("stale-token")).thenReturn(claims);
    when(userService.findUserByEmail("test@example.com")).thenReturn(Optional.of(userWithPassword));

    assertThatThrownBy(() -> authenticationService.confirmPasswordReset("stale-token", "NewPass1!"))
        .isInstanceOf(AuthorizationException.class);
  }
}
