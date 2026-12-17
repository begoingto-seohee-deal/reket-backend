package com.goingon.reketbackend.domain.user.mapper;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.test.autoconfigure.MybatisTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * WBS 3.10 MyBatis 연결 및 동작 검증.
 * 실제 MySQL(Testcontainers) + infra/mysql/init 스키마 기준으로 Mapper를 검증한다.
 * 각 테스트는 @MybatisTest의 트랜잭션으로 끝나면 롤백된다.
 */
@MybatisTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class UserMapperTest {

    @Autowired
    private UserMapper userMapper;

    @Test
    @DisplayName("insert 후 생성된 user_id가 엔티티에 채워지고, id/email로 조회된다")
    void insertAndFind() {
        User user = User.create("mapper-test@reket.com", "{bcrypt}hashed", "테스터", "010-1234-5678");

        int inserted = userMapper.insert(user);

        assertThat(inserted).isEqualTo(1);
        assertThat(user.getUserId()).isNotNull();

        User found = userMapper.findById(user.getUserId()).orElseThrow();
        assertThat(found.getEmail()).isEqualTo("mapper-test@reket.com");
        assertThat(found.getPhoneNumber()).isEqualTo("010-1234-5678");
        assertThat(found.isDeleted()).isFalse();
        assertThat(found.getCreatedAt()).isNotNull();

        assertThat(userMapper.findByEmail("mapper-test@reket.com"))
                .get()
                .extracting(User::getUserId)
                .isEqualTo(user.getUserId());
    }

    @Test
    @DisplayName("없는 사용자는 Optional.empty를 반환한다")
    void findMissing() {
        Optional<User> found = userMapper.findById(Long.MAX_VALUE);

        assertThat(found).isEmpty();
        assertThat(userMapper.findByEmail("nobody@reket.com")).isEmpty();
    }

    @Test
    @DisplayName("같은 이메일로 insert하면 UNIQUE 제약으로 실패한다")
    void duplicateEmail() {
        userMapper.insert(User.create("dup@reket.com", "{bcrypt}hashed", "A", "010-0000-0001"));

        assertThatThrownBy(() ->
                userMapper.insert(User.create("dup@reket.com", "{bcrypt}hashed", "B", "010-0000-0002")))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    @DisplayName("updateProfile은 이름과 전화번호만 바꾸고, 없는 사용자는 0건을 반환한다")
    void updateProfile() {
        User user = User.create("update@reket.com", "{bcrypt}hashed", "이전", "010-0000-0000");
        userMapper.insert(user);

        user.updateProfile("이후", "010-9999-9999");
        int updated = userMapper.updateProfile(user);

        assertThat(updated).isEqualTo(1);
        User found = userMapper.findById(user.getUserId()).orElseThrow();
        assertThat(found.getName()).isEqualTo("이후");
        assertThat(found.getPhoneNumber()).isEqualTo("010-9999-9999");
        assertThat(found.getEmail()).isEqualTo("update@reket.com");
        assertThat(found.getPassword()).isEqualTo("{bcrypt}hashed");

        User missing = User.create("missing@reket.com", "{bcrypt}hashed", "없음", "010-1111-1111");
        assertThat(userMapper.updateProfile(missing)).isZero();
    }
}
