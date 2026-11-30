[![Github Sponsors](https://img.shields.io/static/v1?label=Sponsor&message=%E2%9D%A4&logo=GitHub&link=https://github.com/sponsors/oskardudycz/)](https://github.com/sponsors/oskardudycz/) [![blog](https://img.shields.io/badge/blog-event--driven.io-brightgreen)](https://event-driven.io/?utm_source=event_sourcing_jvm) [![Architecture Weekly](https://img.shields.io/badge/%F0%9F%9A%80-Architecture%20Weekly-important)](https://www.architecture-weekly.com/?utm_source=event_sourcing_jvm) [![LinkedIn](https://img.shields.io/badge/LinkedIn-0077B5?style=for-the-badge&logo=linkedin&logoColor=white)](https://www.linkedin.com/in/oskardudycz/) 

# EventSourcing.JVM

Tutorial, practical samples and other resources about Event Sourcing in JVM. See also my similar repositories for [.NET](https://github.com/oskardudycz/EventSourcing.NetCore) and [NodeJS](https://github.com/oskardudycz/EventSourcing.NodeJS).

- [EventSourcing.JVM](#eventsourcingjvm)
  - [Event Sourcing](#event-sourcing)
    - [What is Event Sourcing?](#what-is-event-sourcing)
    - [What is Event?](#what-is-event)
    - [What is Stream?](#what-is-stream)
    - [Event representation](#event-representation)
    - [Retrieving the current state from events](#retrieving-the-current-state-from-events)
    - [Event Store](#event-store)
  - [Videos](#videos)
    - [Practical introduction to Event Sourcing with Spring Boot and EventStoreDB](#practical-introduction-to-event-sourcing-with-spring-boot-and-eventstoredb)
    - [Facts and Myths about CQRS](#facts-and-myths-about-cqrs)
    - [Let's build the worst Event Sourcing system!](#lets-build-the-worst-event-sourcing-system)
    - [The Light and The Dark Side of the Event-Driven Design](#the-light-and-the-dark-side-of-the-event-driven-design)
    - [Conversation with Yves Lorphelin about CQRS](#conversation-with-yves-lorphelin-about-cqrs)
    - [How to deal with privacy and GDPR in Event-Sourced systems](#how-to-deal-with-privacy-and-gdpr-in-event-sourced-systems)
  - [Support](#support)
  - [Introduction to Event Sourcing self-paced kit](#introduction-to-event-sourcing-self-paced-kit)
    - [Exercises](#exercises)
  - [Event-Driven Architecture Workshop](#event-driven-architecture-workshop)
    - [Event-Driven Architecture exercises](#event-driven-architecture-exercises)
  - [Light and Dark Side of Event-Driven Architecture self-paced kit](#light-and-dark-side-of-event-driven-architecture-self-paced-kit)
  - [Build Your Own Event Store Self-Paced Kit](#build-your-own-event-store-self-paced-kit)
  - [Samples](#samples)
    - [Event Sourcing with Spring Boot and KurrentDB](#event-sourcing-with-spring-boot-and-kurrentdb)
      - [Overview](#overview)
      - [Main assumptions](#main-assumptions)
      - [Prerequisites](#prerequisites)
      - [Tools used](#tools-used)
    - [Event Versioning](#event-versioning)
    - [Uniqueness](#uniqueness)
    - [Hotel Management: Group Checkout](#hotel-management-group-checkout)
    - [E-Commerce: Purchase with Compensation](#e-commerce-purchase-with-compensation)
    - [Stream Metadata](#stream-metadata)
    - [Talk: Shopping Cart](#talk-shopping-cart)
  - [Articles](#articles)
  - [Working on this repository](#working-on-this-repository)
    - [Dev container](#dev-container)
    - [Your own machine](#your-own-machine)
    - [Editor setup](#editor-setup)
    - [Formatting and the pre-commit hook](#formatting-and-the-pre-commit-hook)
  
## Event Sourcing

### What is Event Sourcing?

Event Sourcing is a design pattern in which results of business operations are stored as a series of events. 

It is an alternative way to persist data. In contrast with state-oriented persistence that only keeps the latest version of the entity state, Event Sourcing stores each state change as a separate event.

Thanks for that, no business data is lost. Each operation results in the event stored in the databse. That enables extended auditing and diagnostics capabilities (both technically and business-wise). What's more, as events contains the business context, it allows wide business analysis and reporting.

In this repository I'm showing different aspects, patterns around Event Sourcing. From the basic to advanced practices.

Read more in my article:
-   📝 [How using events helps in a teams' autonomy](https://event-driven.io/en/how_using_events_help_in_teams_autonomy/?utm_source=event_sourcing_jvm)
-   📝 [When not to use Event Sourcing?](https://event-driven.io/en/when_not_to_use_event_sourcing/?utm_source=event_sourcing_jvm)

### What is Event?

Events, represent facts in the past. They carry information about something accomplished. It should be named in the past tense, e.g. _"user added"_, _"order confirmed"_. Events are not directed to a specific recipient - they're broadcasted information. It's like telling a story at a party. We hope that someone listens to us, but we may quickly realise that no one is paying attention.

Events:
- are immutable: _"What has been seen, cannot be unseen"_.
- can be ignored but cannot be retracted (as you cannot change the past).
- can be interpreted differently. The basketball match result is a fact. Winning team fans will interpret it positively. Losing team fans - not so much.

Read more in my articles:
-   📝 [What's the difference between a command and an event?](https://event-driven.io/en/whats_the_difference_between_event_and_command/?utm_source=event_sourcing_jvm)
-   📝 [Events should be as small as possible, right?](https://event-driven.io/en/whats_the_difference_between_event_and_command/?utm_source=event_sourcing_jvm)

### What is Stream?

Events are logically grouped into streams. In Event Sourcing, streams are the representation of the entities. All the entity state mutations ends up as the persisted events. Entity state is retrieved by reading all the stream events and applying them one by one in the order of appearance.

A stream should have a unique identifier representing the specific object. Each event has its own unique position within a stream. This position is usually represented by a numeric, incremental value. This number can be used to define the order of the events while retrieving the state. It can be also used to detect concurrency issues. 

### Event representation

Technically events are messages. 

They may be represented, e.g. in JSON, Binary, XML format. Besides the data, they usually contain:
- **id**: unique event identifier.
- **type**: name of the event, e.g. _"invoice issued"_.
- **stream id**: object id for which event was registered (e.g. invoice id).
- **stream position** (also named _version_, _order of occurrence_, etc.): the number used to decide the order of the event's occurrence for the specific object (stream).
- **timestamp**: representing a time at which the event happened.
- other metadata like `correlation id`, `causation id`, etc.

Sample event JSON can look like:

```json
{
  "id": "e44f813c-1a2f-4747-aed5-086805c6450e",
  "type": "invoice-issued",
  "streamId": "INV/2021/11/01",
  "streamPosition": 1,
  "timestamp": "2021-11-01T00:05:32.000Z",

  "data":
  {
    "issuedTo": {
      "name": "Oscar the Grouch",
      "address": "123 Sesame Street",
    },
    "amount": 34.12,
    "number": "INV/2021/11/01",
    "issuedAt": "2021-11-01T00:05:32.000Z"
  },

  "metadata": 
  {
    "correlationId": "1fecc92e-3197-4191-b929-bd306e1110a4",
    "causationId": "c3cf07e8-9f2f-4c2d-a8e9-f8a612b4a7f1"
  }
}
```

### Retrieving the current state from events

In Event Sourcing, the state is stored in events. Events are logically grouped into streams. Streams can be thought of as the entities' representation. Traditionally (e.g. in relational or document approach), each entity is stored as a separate record.

| Id       | IssuerName       | IssuerAddress     | Amount | Number         | IssuedAt   |
| -------- | ---------------- | ----------------- | ------ | -------------- | ---------- |
| e44f813c | Oscar the Grouch | 123 Sesame Street | 34.12  | INV/2021/11/01 | 2021-11-01 |

 In Event Sourcing, the entity is stored as the series of events that happened for this specific object, e.g. `InvoiceInitiated`, `InvoiceIssued`, `InvoiceSent`. 

```json          
[
    {
        "id": "e44f813c-1a2f-4747-aed5-086805c6450e",
        "type": "invoice-initiated",
        "streamId": "INV/2021/11/01",
        "streamPosition": 1,
        "timestamp": "2021-11-01T00:05:32.000Z",

        "data":
        {
            "issuedTo": {
                "name": "Oscar the Grouch",
                "address": "123 Sesame Street",
            },
            "amount": 34.12,
            "number": "INV/2021/11/01",
            "initiatedAt": "2021-11-01T00:05:32.000Z"
        }
    },        
    {
        "id": "5421d67d-d0fe-4c4c-b232-ff284810fb59",
        "type": "invoice-issued",
        "streamId": "INV/2021/11/01",
        "streamPosition": 2,
        "timestamp": "2021-11-01T00:11:32.000Z",

        "data":
        {
            "issuedTo": "Cookie Monster",
            "issuedAt": "2021-11-01T00:11:32.000Z"
        }
    },        
    {
        "id": "637cfe0f-ed38-4595-8b17-2534cc706abf",
        "type": "invoice-sent",
        "streamId": "INV/2021/11/01",
        "streamPosition": 3,
        "timestamp": "2021-11-01T00:12:01.000Z",

        "data":
        {
            "sentVia": "email",
            "sentAt": "2021-11-01T00:12:01.000Z"
        }
    }
]
```

All of those events shares the stream id (`"streamId": "INV/2021/11/01"`), and have incremented stream position.
We can get to conclusion that in Event Sourcing entity is represented by stream, so sequence of event correlated by the stream id ordered by stream position.

To get the current state of entity we need to perform the stream aggregation process. We're translating the set of events into a single entity. This can be done with the following the steps:
1. Read all events for the specific stream.
2. Order them ascending in the order of appearance (by the event's stream position).
3. Construct the empty object of the entity type (e.g. with default constructor).
4. Apply each event on the entity.

This process is called also _stream aggregation_ or _state rehydration_.

Read more in my article:
-   📝 [Why Partial<Type> is an extremely useful TypeScript feature?](https://event-driven.io/en/partial_typescript/?utm_source=event_sourcing_jvm)
-   📝 [How to get the current entity state from events?](https://event-driven.io/en/how_to_get_the_current_entity_state_in_event_sourcing/?utm_source=event_sourcing_jvm)

### Event Store

Event Sourcing is not related to any type of storage implementation. As long as it fulfils the assumptions, it can be implemented having any backing database (relational, document, etc.). The state has to be represented by the append-only log of events. The events are stored in chronological order, and new events are appended to the previous event. Event Stores are the databases' category explicitly designed for such purpose. 

In the further samples, I'll use [KurrentDB](https://docs.kurrent.io/). It's the battle-tested OSS database created and maintained by the Event Sourcing authorities. It supports many dev environments via gRPC clients, including JVM.

Read more in my article:
-   📝 [What if I told you that Relational Databases are in fact Event Stores?](https://event-driven.io/en/relational_databases_are_event_stores/=event_sourcing_jvm)

## Videos

### Practical introduction to Event Sourcing with Spring Boot and EventStoreDB

<a href="https://www.youtube.com/watch?v=LaUSPtwFLSg" target="_blank"><img src="https://img.youtube.com/vi/LaUSPtwFLSg/0.jpg" alt="Practical introduction to Event Sourcing with Spring Boot and EventStoreDB" width="320" height="240" border="10" /></a>

### Facts and Myths about CQRS

<a href="https://www.youtube.com/watch?v=9COWKz1E32w" target="_blank"><img src="https://img.youtube.com/vi/9COWKz1E32w/0.jpg" alt="Facts and Myths about CQRS" width="320" height="240" border="10" /></a>

### Let's build the worst Event Sourcing system!

<a href="https://www.youtube.com/watch?v=Lu-skMQ-vAw" target="_blank"><img src="https://img.youtube.com/vi/Lu-skMQ-vAw/0.jpg" alt="Let's build the worst Event Sourcing system!" width="320" height="240" border="10" /></a>

### The Light and The Dark Side of the Event-Driven Design

<a href="https://www.youtube.com/watch?v=ZGugOiYcq8k" target="_blank"><img src="https://img.youtube.com/vi/ZGugOiYcq8k/0.jpg" alt="The Light and The Dark Side of the Event-Driven Design" width="320" height="240" border="10" /></a>

### Conversation with [Yves Lorphelin](https://github.com/ylorph/) about CQRS

<a href="https://www.youtube.com/watch?v=D-3N2vQ7ADE" target="_blank"><img src="https://img.youtube.com/vi/D-3N2vQ7ADE/0.jpg" alt="Event Store Conversations: Yves Lorphelin talks to Oskar Dudycz about CQRS (EN)" width="320" height="240" border="10" /></a>

### How to deal with privacy and GDPR in Event-Sourced systems

<a href="https://www.youtube.com/watch?v=7NGlYgobTyY" target="_blank"><img src="https://img.youtube.com/vi/7NGlYgobTyY/0.jpg" alt="How to deal with privacy and GDPR in Event-Sourced systems" width="320" height="240" border="10" /></a>

## Support

Feel free to [create an issue](https://github.com/oskardudycz/EventSourcing.JVM/issues/new) if you have any questions or request for more explanation or samples. I also take **Pull Requests**!

💖 If this repository helped you - I'd be more than happy if you **join** the group of **my official supporters** at:

👉 [Github Sponsors](https://github.com/sponsors/oskardudycz) 

⭐ Star on GitHub or sharing with your friends will also help!

## [Introduction to Event Sourcing self-paced kit](./workshops/introduction-to-event-sourcing/)

Event Sourcing is perceived as a complex pattern. Some believe that it's like Nessie, everyone's heard about it, but rarely seen it. In fact, Event Sourcing is a pretty practical and straightforward concept. It helps build predictable applications closer to business. Nowadays, storage is cheap, and information is priceless. In Event Sourcing, no data is lost. 

The workshop aims to build the knowledge of the general concept and its related patterns for the participants. The acquired knowledge will allow for the conscious design of architectural solutions and the analysis of associated risks. 

The emphasis will be on a pragmatic understanding of architectures and applying it in practice using Marten and KurrentDB.

1. Introduction to Event-Driven Architectures. Differences from the classical approach are foundations and terminology (event, event streams, command, query).
2. What is Event Sourcing, and how is it different from Event Streaming. Advantages and disadvantages.
3. Write model, data consistency guarantees on examples from Marten and KurrentDB.
4. Various ways of handling business logic: Aggregates, Command Handlers, functional approach.
5. Projections, best practices and concerns for building read models from events on the examples from Marten and KurrentDB.
6. Challenges in Event Sourcing and EDA: deliverability guarantees, sequence of event handling, idempotency, etc.
8. Saga, Choreography, Process Manager,  distributed processes in practice.
7. Event Sourcing in the context of application architecture, integration with other approaches (CQRS, microservices, messaging, etc.).
8. Good and bad practices in event modelling.
9. Event Sourcing on production, evolution, events' schema versioning, etc.

You can do the workshop as a self-paced kit. That should give you a good foundation for starting your journey with Event Sourcing and learning tools like Marten and KurrentDB. If you'd like to get full coverage with all nuances of the private workshop, feel free to contact me via [email](mailto:oskar.dudycz@gmail.com).

Read also more in my article [Introduction to Event Sourcing - Self Paced Kit](https://event-driven.io/en/introduction_to_event_sourcing/?utm_source=event_sourcing_jvm).

### Exercises

1. [Events definition](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e01_events_definition).
2. [Getting State from events](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e02_getting_state_from_events).
3. Appending Events:
   - [KurrentDB](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e03_appending_event/kurrentdb)
   - [MongoDB](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e03_appending_event/mongodb)
   - _TODO: Axon Server_
4. Getting State from events read from event store:
   - [KurrentDB](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e04_getting_state_from_events/kurrentdb)
   - [MongoDB](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e04_getting_state_from_events/mongodb)
   - _TODO: Axon Server_
5. Business logic:
   - [General](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e05_business_logic)
   - [Slimmed](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e06_business_logic_slimmed)
6. Application logic with WebApi in Spring Boot:
   - [KurrentDB](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e07_application_logic/kurrentdb)
   - [MongoDB](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e07_application_logic/mongodb)
7. Optimistic Concurrency:
   - [KurrentDB](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e08_optimistic_concurrency/kurrentdb)
   - [MongoDB](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e08_optimistic_concurrency/mongodb)
   - _TODO: Axon Server_
8. Projections:
   - [General](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e09_projections_singlestream)
   - [Idempotency](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e10_projections_singlestream_idempotency)
   - [Eventual Consistency](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e11_projections_singlestream_eventual_consistency)
9. Business Processes:
   - [Events definition](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e12_events_definition)
   - [Entities definition](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e13_entities_definition)
   - [Business processes](./workshops/introduction-to-event-sourcing/exercises/src/test/java/io/eventdriven/introductiontoeventsourcing/e14_businessprocesses)

## [Event-Driven Architecture Workshop](./workshops/event-driven-architecture/)

The workshop builds Event-Driven Architecture knowledge step by step on a single domain, a hotel's guest stays and group checkouts. You start with modelling events and entities, then coordinate a business process across modules, first in memory and then on real message brokers.

### Event-Driven Architecture exercises

Follow the instructions in exercises folders. See the [workshop README](./workshops/event-driven-architecture/) for setup.

1. [Events definition](./workshops/event-driven-architecture/exercises/src/test/java/io/eventdriven/eventdrivenarchitecture/e01_events_definition).
2. [Entities definition](./workshops/event-driven-architecture/exercises/src/test/java/io/eventdriven/eventdrivenarchitecture/e02_entities_definition).
3. [Business processes](./workshops/event-driven-architecture/exercises/src/test/java/io/eventdriven/eventdrivenarchitecture/e03_businessprocesses).
4. [Idempotency](./workshops/event-driven-architecture/exercises/src/test/java/io/eventdriven/eventdrivenarchitecture/e04_idempotency).
5. [Optimistic concurrency](./workshops/event-driven-architecture/exercises/src/test/java/io/eventdriven/eventdrivenarchitecture/e05_optimistic_concurrency).
6. [Consistency](./workshops/event-driven-architecture/exercises/src/test/java/io/eventdriven/eventdrivenarchitecture/e06_consistency).

## [Light and Dark Side of Event-Driven Architecture self-paced kit](./samples/e-commerce/workshop/)

The kit runs the [e-commerce sample](./samples/e-commerce/) and makes it go wrong on purpose, the same way on every machine: lost trace context, duplicates, a broker outage, dead letters, a stuck subscription. A shopper keeps buying, so the dashboards and alerts have traffic. You find out what happened with the browser tools (Grafana, Kafbat UI, the RabbitMQ management UI, pgweb, EventCatalog, Swagger, Springwolf) and with an AI agent that reads the same data through read-only MCP servers. You need only Docker. See the [kit's README](./samples/e-commerce/workshop/) for setup.

1. [Tools](./samples/e-commerce/workshop/e01_tools/).
2. [Integration](./samples/e-commerce/workshop/e02_integration/).
3. [Observability](./samples/e-commerce/workshop/e03_observability/).
4. [Idempotency](./samples/e-commerce/workshop/e04_idempotency/).
5. [Delivery guarantees](./samples/e-commerce/workshop/e05_delivery-guarantees/).
6. [Concurrency and consistency](./samples/e-commerce/workshop/e06_concurrency-and-consistency/).
7. [Ordering](./samples/e-commerce/workshop/e07_ordering/).
8. [Compensation and deadlines](./samples/e-commerce/workshop/e08_compensation-and-deadlines/).
9. Events versioning, in a later version of the kit.
10. [Incidents](./samples/e-commerce/workshop/e10_incidents/).
11. [Test-driven instrumentation](./samples/e-commerce/workshop/e11_test-driven-instrumentation/).

## [Build Your Own Event Store Self-Paced Kit](./workshops/build-your-own-event-store/)

The workshop teaches the event store basics by showing how to build your own Event Store on a relational database. It starts with the tables setup, goes through appending events and event store methods, and finishes with stream aggregation and time travelling. See the [workshop README](./workshops/build-your-own-event-store/) for setup.

1. [Streams and Events Tables](./workshops/build-your-own-event-store/exercises/src/test/java/io/eventdriven/buildyourowneventstore/e01_storage/postgresql)
2. [Appending Events](./workshops/build-your-own-event-store/exercises/src/test/java/io/eventdriven/buildyourowneventstore/e03_create_append_event_function)
3. [Event Store Methods](./workshops/build-your-own-event-store/exercises/src/test/java/io/eventdriven/buildyourowneventstore/e04_event_store_methods)
4. [Stream Aggregation](./workshops/build-your-own-event-store/exercises/src/test/java/io/eventdriven/buildyourowneventstore/e05_stream_aggregation)
5. [Time Travelling](./workshops/build-your-own-event-store/exercises/src/test/java/io/eventdriven/buildyourowneventstore/e06_time_travelling)

## Samples

See also fully working, real-world samples of Event Sourcing and CQRS applications in the [samples folder](./samples/). Each sample is a separate Gradle build with its own README.

Samples are using CQRS architecture. They're sliced based on the business modules and operations. Read more about the assumptions in ["How to slice the codebase effectively?"](https://event-driven.io/en/how_to_slice_the_codebase_effectively/?utm_source=event_sourcing_jvm).

### Event Sourcing with Spring Boot and KurrentDB

#### Overview

Sample is showing basic Event Sourcing flow. It uses [KurrentDB](https://docs.kurrent.io/) for event storage and [Spring Data JPA](https://spring.io/projects/spring-data-jpa) backed with [PostgreSQL](https://www.postgresql.org/) for read models. 

The presented use case is Shopping Cart flow:
1. The customer may add a product to the shopping cart only after opening it.
2. When selecting and adding a product to the basket customer needs to provide the quantity chosen. The product price is calculated by the system based on the current price list.
3. The customer may remove a product with a given price from the cart.
4. The customer can confirm the shopping cart and start the order fulfilment process.
5. The customer may also cancel the shopping cart and reject all selected products.
6. After shopping cart confirmation or cancellation, the product can no longer be added or removed from the cart.

Technically it's modelled as Web API written in [Spring Boot](https://spring.io/projects/spring-boot) and [Java 22](https://www.oracle.com/java/technologies/downloads/). 

There are two variations of those samples:
- [Event Sourcing with Spring Boot and KurrentDB](./samples/event-sourcing-kurrentdb-simple)
- [Event Sourcing with Spring Boot and KurrentDB using Aggregate pattern](./samples/event-sourcing-kurrentdb-aggregates)

#### Main assumptions
- explain basics of Event Sourcing, both from the write model ([KurrentDB](https://docs.kurrent.io/)) and read model part ([PostgreSQL](https://www.postgresql.org/) and [Spring Data JPA](https://spring.io/projects/spring-data-jpa)),
- present that you can join classical approach with Event Sourcing without making a massive revolution,
- [CQRS](https://event-driven.io/en/cqrs_facts_and_myths_explained/) architecture sliced by business features, keeping code that changes together at the same place. Read more in [How to slice the codebase effectively?](https://event-driven.io/en/how_to_slice_the_codebase_effectively/),
- clean, composable (pure) functions for command, events, projections, query handling, minimising the need for marker interfaces. Thanks to that testability and easier maintenance.
- easy to use and self-explanatory fluent API for registering commands and projections with possible fallbacks,
- registering everything into regular DI containers to integrate with other application services.
- pushing the type/signature enforcement on edge, so when plugging to DI.

#### Prerequisites

For running the Event Store examples you need to have:

1. Java JDK 22 or newer - https://www.oracle.com/java/technologies/downloads/. The build compiles and tests with the JDK you start Gradle with. If that JDK is older than 22 (Gradle needs at least 17), Gradle uses an installed JDK 22 or downloads it. CI checks JDK 22, 25 and 27.
2. Installed IntelliJ, Eclipse, VSCode or other preferred IDE.
3. [Docker](https://store.docker.com/search?type=edition&offering=community) installed.

#### Tools used

1. [KurrentDB](https://www.kurrent.io/kurrentdb) - Event Store 
2. [PostgreSQL](https://www.postgresql.org/) - Read Models
3. [Spring Boot](https://spring.io/projects/spring-boot) - Web Application framework

### [Event Versioning](./samples/events-versioning)
Shows how to handle basic event schema versioning scenarios using event and stream transformations (e.g. upcasting):
- [Simple mapping](./samples/events-versioning/#simple-mapping)
  - [New not required property](./samples/events-versioning/#new-not-required-property)
  - [New required property](./samples/events-versioning/#new-required-property)
  - [Renamed property](./samples/events-versioning/#renamed-property)
- [Upcasting](./samples/events-versioning/#upcasting)
  - [Changed Structure](./samples/events-versioning/#changed-structure)
  - [New required property](./samples/events-versioning/#new-required-property-1)
- [Downcasters](./samples/events-versioning/#downcasters)
- [Events Transformations](./samples/events-versioning/#events-transformations)
- [Stream Transformation](./samples/events-versioning/#stream-transformation)
- [Summary](./samples/events-versioning/#summary)
- 📝 [Simple patterns for events schema versioning](https://event-driven.io/en/simple_events_versioning_patterns/?utm_source=event_sourcing_jvm) 

### [Uniqueness](./samples/uniqueness/)
Shows how to handle unique constraint checks in an event-sources system. Explains various techniques, like:
- talking to business,
- stream id design,
- reservation pattern.

Read more in [How to ensure uniqueness in Event Sourcing](https://event-driven.io/en/uniqueness-in-event-sourcing/?utm_source=event_sourcing_jvm).

### [Hotel Management: Group Checkout](./samples/hotel-management/)
Shows how to handle a distributed process in Event Sourcing on a batch operation, the group checkout of hotel guests. Compares three styles:
- saga,
- process manager,
- choreography.

Read more in [Saga and Process Manager - distributed processes in practice](https://event-driven.io/en/saga_process_manager_distributed_transactions/?utm_source=event_sourcing_jvm).

### [E-Commerce: Purchase with Compensation](./samples/e-commerce/)
Shows how to handle a distributed process across modules of an online shop, where a later step can fail after earlier steps have finished. The [Light and Dark Side of Event-Driven Architecture self-paced kit](./samples/e-commerce/workshop/) runs it with faults switched on. Explains:
- compensating failures,
- internal vs external events,
- channels and queues on Kafka and RabbitMQ,
- delivering messages reliably with the event store as outbox, on KurrentDB, PostgreSQL or in memory,
- a web API and shop pages that read eventually consistent views without showing errors,
- testing the whole application from the outside: its web API, its messages and its pages in a browser,
- tracing a purchase in Grafana, with dashboards, business metrics and alerts,
- documenting the messages and the context map in EventCatalog.

[HOWTO.md](./samples/e-commerce/HOWTO.md) takes you through one purchase, step by step. Read more in [No, it can never happen!](https://event-driven.io/en/no_it_can_never_happen/?utm_source=event_sourcing_jvm).

### [Stream Metadata](./samples/stream-metadata/)
Shows, as tests, how KurrentDB's stream metadata limits what a stream read returns: `$maxCount` keeps the last events, `$maxAge` keeps the events younger than a given age, and `$tb` (truncate before) hides the events before a position.

### [Talk: Shopping Cart](./samples/talk/)
The shopping cart code used in a talk: its commands, events and command handler, stored in KurrentDB.

## Articles

Read also more on the **Event Sourcing** and **CQRS** topics in my [blog](https://event-driven.io/?utm_source=event_sourcing_jvm) posts:
-   📝 [What's the difference between a command and an event?](https://event-driven.io/en/whats_the_difference_between_event_and_command/?utm_source=event_sourcing_jvm)
-   📝 [Event Streaming is not Event Sourcing!](https://event-driven.io/en/event_streaming_is_not_event_sourcing/?utm_source=event_sourcing_jvm)
-   📝 [Events should be as small as possible, right?](https://event-driven.io/en/events_should_be_as_small_as_possible/?utm_source=event_sourcing_jvm)
-   📝 [How to get the current entity state from events?](https://event-driven.io/en/how_to_get_the_current_entity_state_in_event_sourcing/?utm_source=event_sourcing_jvm)
-   📝 [How to ensure uniqueness in Event Sourcing](https://event-driven.io/en/uniqueness-in-event-sourcing/?utm_source=event_sourcing_jvm)
-   📝 [Anti-patterns in event modelling - Property Sourcing](https://event-driven.io/en/property-sourcing/?utm_source=event_sourcing_jvm)
-   📝 [Anti-patterns in event modelling - State Obsession](https://event-driven.io/en/state-obsession/?utm_source=event_sourcing_jvm)
-   📝 [Why a bank account is not the best example of Event Sourcing?](https://event-driven.io/en/bank_account_event_sourcing/?utm_source=event_sourcing_jvm)
-   📝 [When not to use Event Sourcing?](https://event-driven.io/en/when_not_to_use_event_sourcing/?utm_source=event_sourcing_jvm)
-   📝 [CQRS facts and myths explained](https://event-driven.io/en/cqrs_facts_and_myths_explained/?utm_source=event_sourcing_jvm)
-   📝 [How to slice the codebase effectively?](https://event-driven.io/en/how_to_slice_the_codebase_effectively/?utm_source=event_sourcing_jvm)
-   📝 [Generic does not mean Simple](https://event-driven.io/en/generic_does_not_mean_simple/?utm_source=event_sourcing_jvm)
-   📝 [Can command return a value?](https://event-driven.io/en/can_command_return_a_value/?utm_source=event_sourcing_jvm)
-   📝 [Twelve things I learned about Java during my last code review](https://event-driven.io/en/12_things_I_learned_on_last_pull_request_review/?utm_source=event_sourcing_jvm)
-   📝 [How to use ETag header for optimistic concurrency](https://event-driven.io/en/how_to_use_etag_header_for_optimistic_concurrency/?utm_source=event_sourcing_jvm)
-   📝 [Dealing with Eventual Consistency and Idempotency in MongoDB projections](https://event-driven.io/en/dealing_with_eventual_consistency_and_idempotency_in_mongodb_projections/?utm_source=event_sourcing_jvm)
-   📝 [Long-polling, how to make our async API synchronous](https://event-driven.io/en/long_polling_and_eventual_consistency/?utm_source=event_sourcing_jvm)
-   📝 [A simple trick for idempotency handling in the Elastic Search read model](https://event-driven.io/en/simple_trick_for_idempotency_handling_in_elastic_search_readm_model/?utm_source=event_sourcing_jvm)
-   📝 [How to (not) do the events versioning?](https://event-driven.io/en/how_to_do_event_versioning/?utm_source=event_sourcing_jvm)
-   📝 [Simple patterns for events schema versioning](https://event-driven.io/en/simple_events_versioning_patterns/?utm_source=event_sourcing_jvm)
-   📝 [How to create projections of events for nested object structures?](https://event-driven.io/en/how_to_create_projections_of_events_for_nested_object_structures/?utm_source=event_sourcing_jvm)
-   📝 [How to scale projections in the event-driven systems?](https://event-driven.io/en/how_to_scale_projections_in_the_event_driven_systems/?utm_source=event_sourcing_jvm)
-   📝 [Immutable Value Objects are simpler and more useful than you think!](https://event-driven.io/en/immutable_value_objects/?utm_source=event_sourcing_jvm)
-   📝 [How using events helps in a teams' autonomy](https://event-driven.io/en/how_using_events_help_in_teams_autonomy/?utm_source=event_sourcing_jvm)
-   📝 [What texting your Ex has to do with Event-Driven Design?](https://event-driven.io/en/what_texting_ex_has_to_do_with_event_driven_design/?utm_source=event_sourcing_jvm)
-   📝 [What if I told you that Relational Databases are in fact Event Stores?](https://event-driven.io/en/relational_databases_are_event_stores/?utm_source=event_sourcing_jvm)
-   📝 [Are Temporal Tables an alternative to Event Sourcing?](https://event-driven.io/en/temporal_tables_and_event_sourcing/?utm_source=event_sourcing_jvm)
-   📝 [Optimistic concurrency for pessimistic times](https://event-driven.io/en/optimistic_concurrency_for_pessimistic_times/?utm_source=event_sourcing_jvm)
-   📝 [Outbox, Inbox patterns and delivery guarantees explained](https://event-driven.io/en/outbox_inbox_patterns_and_delivery_guarantees_explained/?utm_source=event_sourcing_jvm)
-   📝 [Saga and Process Manager - distributed processes in practice](https://event-driven.io/en/saga_process_manager_distributed_transactions/?utm_source=event_sourcing_jvm)


## Working on this repository

Each sample and each workshop folder is a separate Gradle build. You can open the whole repository or just one of those folders, for example `samples/e-commerce`: each folder has its own dev container and editor setup, so it works the same on its own.

### Dev container

The quickest start is the dev container. It ships with the JDK, the recommended VS Code extensions, and the Git hooks already configured:

1. Install [Docker](https://docs.docker.com/engine/install/) and [VS Code](https://code.visualstudio.com/) with the **Dev Containers** extension.
2. Open the repository root, or one sample or workshop folder, and run **Dev Containers: Reopen in Container**.

A sample's or workshop's container mounts the whole repository and opens that folder, so Git and the hooks work there too. The container uses your machine's Docker, so the tests can start KurrentDB, PostgreSQL and MongoDB with Testcontainers. One exception: if the Docker Compose Kafka from `workshops/event-driven-architecture` runs, the Kafka tests in the container fail, because that Kafka advertises `localhost:9092`, which inside the container is the container itself. Stop it, and the tests start their own Kafka.

### Your own machine

Install Java 22 or newer, and Docker. The builds compile for Java 22, and Gradle builds and tests with the JDK you start it with, so a newer JDK works too. If that JDK is older than 22 (Gradle needs at least 17), Gradle uses an installed JDK 22 or downloads it. CI checks JDK 22, 25 and 27.

Then build and test from a sample or workshop folder:

```shell
cd samples/uniqueness
./gradlew build
```

The tests start their databases with Testcontainers. To reuse a running KurrentDB instead, start it with Docker Compose from the repository root (`docker compose --profile kurrentdb up`), and the tests connect to it.

### Editor setup

**VS Code** - open a sample or workshop folder, or the root workspace file: `code EventSourcing.JVM.code-workspace`. Accept the recommended extensions when prompted (or run the **Install All Recommended Extensions** task). Format-on-save then matches the build exactly, so your changes stay clean as you type.

The common Gradle commands are also VS Code tasks (_Ctrl+Shift+P → Run Task_); **compile** is the default build (Ctrl+Shift+B). In a sample or workshop folder, the tasks run in that build. At the repository root, they run in the build that holds the file open in the editor.

**IntelliJ IDEA** - import a sample or workshop folder as a Gradle project and accept the prompt to install the **palantir-java-format** plugin. Enabling palantir-java-format keeps editor formatting in step with the build.

### Formatting and the pre-commit hook

[Spotless](https://github.com/diffplug/spotless) formats the Java code with [palantir-java-format](https://github.com/palantir/palantir-java-format), with each folder's Gradle build as the single source of truth. The editor integrations and the pre-commit hook both defer to this same config, so once your environment is set up you rarely touch it directly. `./gradlew spotlessApply` reformats everything in a build. Formatting never fails a build or CI, but the pre-commit hook stops a commit with unformatted code.

To get the pre-commit hook on your own machine, point Git at the shared hooks once (the dev containers already do this for you):

```shell
git config core.hooksPath .githooks
```

Before each commit, it runs the formatter in each build that has staged Java files. If the formatter changes a staged file, the hook stops the commit and lists the files. It doesn't stage the changes, so you can review them with `git diff`, stage them and commit again.

**EventSourcing.JVM** is Copyright &copy; 2022 [Oskar Dudycz](http://event-driven.io) and other contributors under the [MIT license](LICENSE).
