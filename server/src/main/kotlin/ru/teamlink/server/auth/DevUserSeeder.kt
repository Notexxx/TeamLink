package ru.teamlink.server.auth

import org.slf4j.LoggerFactory
import ru.teamlink.shared.model.Role

class DevUserSeeder(
    private val userRepository: UserRepository,
    private val passwordHasher: PasswordHasher,
) {
    private val logger = LoggerFactory.getLogger(DevUserSeeder::class.java)

    fun seedIfEmpty() {
        if (userRepository.findAll().isNotEmpty()) {
            return
        }

        val seedUsers = listOf(
            SeedUser("admin@teamlink.test", "Администратор Системы", "admin123", Role.ADMIN),
            SeedUser("manager@teamlink.test", "Руководитель Проектов", "manager123", Role.MANAGER),
            SeedUser("executor@teamlink.test", "Разработчик Исполнитель", "executor123", Role.EXECUTOR),
        )

        seedUsers.forEach { user ->
            userRepository.create(
                NewUserData(
                    email = user.email,
                    fullName = user.fullName,
                    passwordHash = passwordHasher.hash(user.password),
                    role = user.role,
                ),
            )
        }

        logger.info("Seeded {} demo users into empty database", seedUsers.size)
    }

    private data class SeedUser(
        val email: String,
        val fullName: String,
        val password: String,
        val role: Role,
    )
}
