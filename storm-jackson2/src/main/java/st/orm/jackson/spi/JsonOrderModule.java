/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.jackson.spi;

import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationConfig;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.deser.ValueInstantiator;
import com.fasterxml.jackson.databind.deser.ValueInstantiators;
import com.fasterxml.jackson.databind.module.SimpleModule;
import java.util.HashSet;
import java.util.LinkedHashSet;

/**
 * Lets a set keep the order of the JSON, as a list and a map do. Jackson creates a {@link HashSet} for it.
 *
 * <p>Only the collection that Jackson creates by itself is another one: a deserializer for the type, of the field or of
 * a module of the application, is used as it is.</p>
 *
 * @since 1.18
 */
final class JsonOrderModule extends SimpleModule {

    JsonOrderModule() {
        super("StormJsonOrder");
    }

    @Override
    public void setupModule(SetupContext context) {
        super.setupModule(context);
        context.addValueInstantiators(new SetInstantiators());
    }

    private static final class SetInstantiators extends ValueInstantiators.Base {

        @Override
        public ValueInstantiator findValueInstantiator(DeserializationConfig config,
                                                       BeanDescription beanDescription,
                                                       ValueInstantiator defaultInstantiator) {
            return beanDescription.getBeanClass() == HashSet.class ? new SetInstantiator() : defaultInstantiator;
        }
    }

    private static final class SetInstantiator extends ValueInstantiator.Base {

        SetInstantiator() {
            super(LinkedHashSet.class);
        }

        @Override
        public boolean canCreateUsingDefault() {
            return true;
        }

        @Override
        public Object createUsingDefault(DeserializationContext context) {
            return new LinkedHashSet<>();
        }
    }
}
