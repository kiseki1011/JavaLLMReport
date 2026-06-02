package io.demo.ann;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR})
public @interface LLMGenerated {

    LLMInvolvement llmInvolvement();

    Evaluation evaluation() default Evaluation.NOT_REVIEWED;

    String evaluationReason() default "";

    String generatedAt() default "";

    String model() default "";

    String agentName() default "";

    String reviewedBy() default "";

    String reviewedAt() default "";
}
