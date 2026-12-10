package com.watchtower.admin.user;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByUsername(String username);

    Optional<User> findByUsernameIgnoreCase(String username);

    List<User> findAllByEmailIgnoreCase(String email);

    /** For duplicate checks: names that differ only in case would pass for each other. */
    boolean existsByUsernameIgnoreCase(String username);

    boolean existsByUsernameIgnoreCaseAndIdNot(String username, UUID id);

    @Query("select u.email from User u " + "where u.role in ('SYS_ADMIN','ADMIN') and u.email is not null")
    List<String> findAdminEmails();

    @Query("select u.phoneNumber from User u " + "where u.role in ('SYS_ADMIN','ADMIN') and u.phoneNumber is not null")
    List<String> findAdminPhoneNumbers();

    @Query(
            value = "SELECT u.email FROM users u "
                    + "JOIN user_application_assignments a ON a.user_id = u.id "
                    + "WHERE a.application_id = :applicationId AND u.role = 'USER' "
                    + "AND u.email IS NOT NULL",
            nativeQuery = true)
    List<String> findAssignedUserEmails(@Param("applicationId") Long applicationId);

    @Query(
            value = "SELECT u.phone_number FROM users u "
                    + "JOIN user_application_assignments a ON a.user_id = u.id "
                    + "WHERE a.application_id = :applicationId AND u.role = 'USER' "
                    + "AND u.phone_number IS NOT NULL",
            nativeQuery = true)
    List<String> findAssignedUserPhoneNumbers(@Param("applicationId") Long applicationId);

    @Query(
            value = "SELECT uaa.application_id FROM user_application_assignments uaa "
                    + "JOIN users u ON u.id = uaa.user_id "
                    + "WHERE u.username = :username",
            nativeQuery = true)
    List<Long> findAssignedApplicationIds(@Param("username") String username);

    long countByRole(String role);

    java.util.List<User> findByRole(String role);
}
