package com.operationspilot.notification.service;

import com.operationspilot.common.exception.ResourceNotFoundException;
import com.operationspilot.common.exception.UnauthorizedException;
import com.operationspilot.common.tenant.TenantContext;
import com.operationspilot.notification.dto.NotificationDto;
import com.operationspilot.notification.email.EmailProvider;
import com.operationspilot.notification.entity.Notification;
import com.operationspilot.notification.entity.NotificationType;
import com.operationspilot.notification.repository.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notificationRepository;
    private final EmailProvider emailProvider;

    public NotificationService(NotificationRepository notificationRepository, EmailProvider emailProvider) {
        this.notificationRepository = notificationRepository;
        this.emailProvider = emailProvider;
    }

    @Transactional(readOnly = true)
    public List<NotificationDto> getNotifications(UUID userId) {
        UUID orgId = TenantContext.getCurrentTenant();
        if (orgId == null) {
            return Collections.emptyList();
        }
        return notificationRepository.findVisibleNotifications(orgId, userId).stream()
                .map(NotificationDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public long getUnreadCount(UUID userId) {
        UUID orgId = TenantContext.getCurrentTenant();
        if (orgId == null) {
            return 0L;
        }
        return notificationRepository.countUnread(orgId, userId);
    }

    @Transactional
    public NotificationDto markAsRead(UUID id) {
        return markAsRead(id, null);
    }

    @Transactional
    public NotificationDto markAsRead(UUID id, UUID userId) {
        UUID orgId = TenantContext.requireCurrentTenant();
        Notification notification = notificationRepository.findByIdAndOrganizationId(id, orgId)
                .orElseThrow(() -> new ResourceNotFoundException("Notification", id));
        if (notification.getUserId() != null && (userId == null || !notification.getUserId().equals(userId))) {
            throw new UnauthorizedException("You are not authorized to modify this notification");
        }
        notification.setRead(true);
        return NotificationDto.from(notificationRepository.save(notification));
    }

    @Transactional
    public int markAllAsRead(UUID userId) {
        UUID orgId = TenantContext.getCurrentTenant();
        if (orgId == null) {
            return 0;
        }
        return notificationRepository.markAllAsRead(orgId, userId);
    }

    @Transactional
    public NotificationDto sendNotification(UUID organizationId, UUID userId, String title, String message, NotificationType type, String linkUrl) {
        Notification notification = new Notification(organizationId, userId, title, message, type, linkUrl);
        notification = notificationRepository.save(notification);
        log.info("Persisted in-app notification id={} for org={} user={} type={}",
                notification.getId(), organizationId, userId, type);
        return NotificationDto.from(notification);
    }

    public void sendEmailNotification(String toAddress, String subject, String body) {
        try {
            emailProvider.sendEmail(toAddress, subject, body);
        } catch (Exception e) {
            log.warn("Failed to dispatch email notification to {}: {}", toAddress, e.getMessage());
        }
    }

    public void sendEmail(String recipient, String subject, String body) {
        sendEmailNotification(recipient, subject, body);
    }
}
