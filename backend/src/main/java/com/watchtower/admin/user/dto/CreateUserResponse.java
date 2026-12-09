package com.watchtower.admin.user.dto;

public record CreateUserResponse(java.util.UUID id, String username, String role, String temporaryPassword) {}
