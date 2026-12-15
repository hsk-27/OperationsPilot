package com.operationspilot.identity.security;

import com.operationspilot.identity.domain.Role;
import com.operationspilot.identity.domain.User;
import com.operationspilot.identity.repository.UserRepository;
import com.operationspilot.organization.entity.OrganizationMembership;
import com.operationspilot.organization.repository.OrganizationMembershipRepository;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;
    private final OrganizationMembershipRepository membershipRepository;

    public CustomUserDetailsService(UserRepository userRepository, OrganizationMembershipRepository membershipRepository) {
        this.userRepository = userRepository;
        this.membershipRepository = membershipRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + email));

        List<OrganizationMembership> activeMemberships = membershipRepository.findByUserId(user.getId()).stream()
                .filter(m -> "ACTIVE".equalsIgnoreCase(m.getStatus()))
                .toList();
        UUID defaultOrgId = activeMemberships.isEmpty() ? null : activeMemberships.get(0).getOrganizationId();
        Role effectiveRole = activeMemberships.isEmpty() ? user.getRole() : activeMemberships.get(0).getRole();

        return UserPrincipal.create(user, defaultOrgId, effectiveRole);
    }

    @Transactional(readOnly = true)
    public UserDetails loadUserByIdAndOrg(UUID userId, UUID organizationId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with id: " + userId));

        var membership = membershipRepository.findByOrganizationIdAndUserId(organizationId, userId)
                .filter(m -> "ACTIVE".equalsIgnoreCase(m.getStatus()))
                .orElse(null);
        Role effectiveRole = membership != null ? membership.getRole() : user.getRole();
        return UserPrincipal.create(user, organizationId, effectiveRole);
    }
}
