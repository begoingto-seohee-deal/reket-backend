package com.goingon.reketbackend.domain.product.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

// MySQL TEXT의 저장 한도는 문자 수가 아닌 인코딩된 바이트 수로 결정된다.
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = Utf8ByteLength.Validator.class)
public @interface Utf8ByteLength {
    int max();
    String message() default "UTF-8 기준 {max}바이트 이하여야 합니다.";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<Utf8ByteLength, String> {
        private int max;

        @Override
        public void initialize(Utf8ByteLength constraint) {
            max = constraint.max();
        }

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || (value.length() <= max && value.getBytes(StandardCharsets.UTF_8).length <= max);
        }
    }
}
