package com.manhthang.cineseat.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.util.HashSet;
import java.util.Set;

@Entity

@Getter
@Setter
@Builder

@Table(name = "users")
@NoArgsConstructor
@AllArgsConstructor
public class Users extends AbstractEntity{
    @NotBlank
    @Column(nullable = false, unique = true, length = 100)
    private String username;

    @Email
    @NotBlank
    @Column(nullable = false, unique = true, length = 100)
    private String email;

    @NotBlank
    @Column(nullable = false)
    private String password;
    //@Builder.Default // neu khong co cai nay thi gia tri mac dinh khi su dung builder se bi bypass
    @Builder.Default
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "user_roles",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "role_id")
    )
    private Set<Roles> roles = new HashSet<>();
    @Builder.Default
    @Column(nullable = false)
    private Boolean enabled = true;
    @Builder.Default
    @Column(nullable = false)
    private Boolean accountLocked = false;
    @Builder.Default
    @Column(nullable = false)
    private Boolean accountExpired = false;

}
