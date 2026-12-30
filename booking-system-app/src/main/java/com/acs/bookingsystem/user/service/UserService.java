package com.acs.bookingsystem.user.service;

import com.acs.bookingsystem.booking.service.BookingService;
import com.acs.bookingsystem.common.email.EmailService;
import com.acs.bookingsystem.common.exception.NotFoundException;
import com.acs.bookingsystem.common.exception.RequestException;
import com.acs.bookingsystem.common.exception.model.ErrorCode;
import com.acs.bookingsystem.invoice.service.InvoiceService;
import com.acs.bookingsystem.user.entity.User;
import com.acs.bookingsystem.user.model.UserProfile;
import com.acs.bookingsystem.user.repository.UserRepository;
import com.acs.bookingsystem.user.repository.UserSpecifications;
import com.acs.bookingsystem.user.request.InviteRequest;
import com.acs.bookingsystem.user.request.RegisterRequest;
import com.acs.bookingsystem.user.request.UpdateUserInfoRequest;
import com.acs.bookingsystem.user.response.InviteResponse;
import com.acs.bookingsystem.user.response.UserStatusResponse;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {

  private final UserRepository userRepository;
  private final BookingService bookingService;
  private final EmailService emailService;
  private final InvoiceService invoiceService;

  @Value("${registration.url}")
  private String registrationUrl;

  @PreAuthorize("hasRole('ROLE_ADMIN')")
  public User getUserByUid(UUID uid) {
    return userRepository
        .findByUid(uid)
        .orElseThrow(
            () ->
                new NotFoundException(
                    "Cannot find user with uid " + uid, ErrorCode.INVALID_USER_UID));
  }

  public UserProfile getUserProfile(User user) {
    return toProfile(user);
  }

  @PreAuthorize("hasRole('ROLE_ADMIN')")
  public UserProfile getUserProfileByUid(UUID uid) {
    return toProfile(getUserByUid(uid));
  }

  @PreAuthorize("hasRole('ROLE_ADMIN')")
  public Page<UserProfile> getUserProfiles(int page, int size, String search) {
    return userRepository
        .findAll(
            UserSpecifications.matchesSearch(search),
            PageRequest.of(page, size, Sort.by("lastName", "firstName")))
        .map(this::toProfile);
  }

  @PreAuthorize("hasRole('ROLE_ADMIN')")
  public InviteResponse invite(InviteRequest request) {
    userRepository
        .findByEmail(request.email())
        .ifPresent(
            u -> {
              throw new RequestException(
                  "User with email " + request.email() + " is already invited.",
                  ErrorCode.INVALID_INVITATION_REQUEST);
            });

    User user =
        userRepository.save(User.builder().email(request.email()).role(request.role()).build());

    emailService.sendInvitationEmail(request.email(), registrationUrl);

    return InviteResponse.builder()
        .uid(user.getUid())
        .email(user.getEmail())
        .role(user.getRole())
        .build();
  }

  public User registerUser(RegisterRequest request, String encodedPassword) {
    User user =
        userRepository
            .findByEmail(request.email())
            .orElseThrow(
                () ->
                    new RequestException(
                        "Email " + request.email() + " has not been invited.",
                        ErrorCode.INVALID_REGISTRATION_REQUEST));

    if (user.getPassword() != null) {
      throw new RequestException(
          "Email " + request.email() + " is already registered.",
          ErrorCode.INVALID_REGISTRATION_REQUEST);
    }

    user.setPassword(encodedPassword);
    user.setFirstName(request.firstName());
    user.setLastName(request.lastName());
    user.setPhoneNumber(request.phoneNumber());
    user.setLocked(false);
    user.setEnabled(true);
    return userRepository.save(user);
  }

  @Transactional
  public UserProfile updateUserInfo(User user, UpdateUserInfoRequest request) {
    if (request.firstName() != null && !request.firstName().isBlank()) {
      user.setFirstName(request.firstName());
    }
    if (request.lastName() != null && !request.lastName().isBlank()) {
      user.setLastName(request.lastName());
    }
    if (request.phoneNumber() != null && !request.phoneNumber().isBlank()) {
      user.setPhoneNumber(request.phoneNumber());
    }

    return toProfile(userRepository.save(user));
  }

  public User updatePassword(User user, String encodedPassword) {
    user.setPassword(encodedPassword);
    return userRepository.save(user);
  }

  @Transactional
  public UserStatusResponse disableUser(User user) {
    return applyDisable(user, user);
  }

  @PreAuthorize("hasRole('ROLE_ADMIN')")
  public UserStatusResponse enableUser(UUID uid) {
    User user = getUserByUid(uid);
    user.setEnabled(true);
    userRepository.save(user);
    return UserStatusResponse.builder().uid(user.getUid()).enabled(true).build();
  }

  @PreAuthorize("hasRole('ROLE_ADMIN')")
  @Transactional
  public UserStatusResponse disableUser(UUID uid, User admin) {
    return applyDisable(getUserByUid(uid), admin);
  }

  private UserStatusResponse applyDisable(User user, User cancelledBy) {
    user.setEnabled(false);
    userRepository.save(user);
    bookingService.cancelAllBookingsByUserId(user.getId(), cancelledBy);
    invoiceService.issueFinalInvoice(user);
    return UserStatusResponse.builder().uid(user.getUid()).enabled(false).build();
  }

  public Optional<User> findUserByEmail(String email) {
    return userRepository.findByEmail(email);
  }

  public void resetPassword(User user, String encodedPassword) {
    user.setPassword(encodedPassword);
    userRepository.save(user);
  }

  public boolean isEmailInvited(String email) {
    return userRepository.findByEmail(email).map(user -> user.getPassword() == null).orElse(false);
  }

  private UserProfile toProfile(User user) {
    return UserProfile.builder()
        .uid(user.getUid())
        .firstName(user.getFirstName())
        .lastName(user.getLastName())
        .email(user.getEmail())
        .phoneNumber(user.getPhoneNumber())
        .enabled(user.isEnabled())
        .role(user.getRole())
        .build();
  }
}
