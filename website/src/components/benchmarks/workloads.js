// Results from the reproducible suite: one tuned PostgreSQL 17 container over TCP, JMH,
// 5 forks, 5x3s measured iterations, single thread. Values are the median fork in us/op, with
// the fork range [fastest–slowest] in brackets (see the benchmark repository's methodology). Rows are same-session comparisons; the bare SELECT 1 baseline measured ~120 us
// on this runner.
export const LIBS = {
  jdbc: {name: 'JDBC', cls: 'jdbc'},
  storm: {name: 'Storm', cls: 'storm'},
  hibernate: {name: 'Hibernate', cls: ''},
  jooq: {name: 'jOOQ', cls: ''},
  exposed: {name: 'Exposed', cls: ''},
  exposedDao: {name: 'Exposed DAO', cls: ''},
  ktorm: {name: 'Ktorm', cls: ''},
  jimmer: {name: 'Jimmer', cls: ''},
};

export const WORKLOADS = [
  {
    id: 'singleRowById',
    title: 'Primary key lookup',
    desc: 'Load one visit by primary key. The purest round-trip test: one query, one row.',
    results: {jdbc: [173.8, 173.2, 175.4], storm: [178.2, 177.1, 180.3], jimmer: [190.6, 188.1, 194.8], hibernate: [193.8, 190.0, 194.5], jooq: [204.3, 202.0, 205.1], ktorm: [206.8, 203.9, 208.4], exposed: [343.3, 340.2, 345.3], exposedDao: [361.9, 358.5, 362.8]},
    mark: ['exposed', 'exposedDao'],
    note: '† Every read runs in a transaction, with a BEGIN and a COMMIT.',
  },
  {
    id: 'selectedColumns',
    title: 'Selected columns',
    desc: 'Three columns across three tables into a flat row type, one hundred rows.',
    results: {jdbc: [964.9, 957.1, 970.8], hibernate: [980.1, 975.6, 989.0], storm: [985.5, 982.6, 993.1], jimmer: [989.2, 977.3, 1001.5], jooq: [1011.4, 1003.0, 1023.9], ktorm: [1017.1, 995.1, 1021.9], exposed: [1169.6, 1163.7, 1173.5], exposedDao: [1198.6, 1195.5, 1205.6]},
  },
  {
    id: 'dynamic',
    title: 'Dynamic query',
    desc: 'A filtered search assembled at runtime from a cycling set of optional predicates.',
    results: {jdbc: [755.7, 752.8, 764.4], jimmer: [774.2, 769.9, 776.4], hibernate: [775.4, 757.4, 786.6], storm: [777.7, 774.1, 778.6], ktorm: [784.6, 779.2, 798.6], jooq: [792.3, 791.1, 797.5], exposedDao: [958.1, 952.8, 959.4], exposed: [958.5, 954.7, 970.1]},
  },
  {
    id: 'multiStatement',
    title: 'Create then amend',
    desc: 'Insert a visit, then amend it by its generated key, in one transaction.',
    results: {jdbc: [602.6, 599.8, 605.1], storm: [631.9, 626.0, 636.4], exposed: [635.1, 632.1, 642.2], hibernate: [640.2, 637.0, 641.9], ktorm: [650.3, 649.4, 656.9], jimmer: [680.1, 674.0, 684.9], exposedDao: [680.7, 677.5, 694.6], jooq: [790.0, 787.8, 794.8]},
  },
  {
    id: 'updateById',
    title: 'Read, modify, update',
    desc: 'Read one owner, change one field, persist atomically with one UPDATE.',
    results: {jdbc: [523.6, 520.1, 525.5], storm: [538.4, 536.9, 547.1], exposed: [541.4, 540.1, 546.4], hibernate: [557.2, 554.7, 566.6], jimmer: [562.0, 559.5, 575.9], exposedDao: [576.4, 574.1, 581.4], ktorm: [580.3, 573.3, 581.0], jooq: [706.6, 706.2, 712.0]},
  },
  {
    id: 'graphInsert',
    title: 'Graph insert',
    desc: 'Write 20 owner-to-pet-to-visit graphs, generated keys threaded level to level.',
    results: {jdbc: [2504.0, 2462.3, 2542.3], storm: [2752.2, 2717.8, 2789.0], ktorm: [2766.4, 2743.0, 2778.6], exposedDao: [2827.8, 2807.3, 2901.1], exposed: [2847.5, 2826.7, 2877.8], jooq: [2973.0, 2964.2, 3014.9], hibernate: [4004.0, 3971.0, 4077.2], jimmer: [4004.6, 3960.3, 4060.4]},
  },
  {
    id: 'batchInsert',
    title: 'Batch insert',
    desc: 'Insert 100 visits atomically and fetch their database-generated keys.',
    results: {jdbc: [3413.1, 3382.8, 3451.4], storm: [3620.8, 3613.4, 3734.6], ktorm: [3688.4, 3650.3, 3744.8], exposed: [3809.8, 3779.0, 3857.5], jooq: [3915.3, 3829.8, 3987.7], jimmer: [6242.3, 6181.2, 6324.1], hibernate: [6343.1, 6294.2, 6372.2], exposedDao: [7184.8, 6963.7, 7215.4]},
  },
  {
    id: 'keyset',
    title: 'Keyset pagination',
    desc: 'One page of 20 rows by keyset (seek) pagination, object graph materialized.',
    results: {jdbc: [384.1, 381.0, 391.9], storm: [445.8, 444.3, 447.7], hibernate: [484.9, 483.2, 486.8], jooq: [496.4, 493.6, 500.3], exposed: [613.2, 607.6, 627.9], jimmer: [896.9, 892.8, 898.9], exposedDao: [910.4, 903.2, 919.2], ktorm: [1029.9, 1022.5, 1035.6]},
  },
  {
    id: 'joinWithMapping10',
    title: 'Three-table join · 10 rows',
    desc: 'Load pets with owner and city hydrated through a single three-table join.',
    results: {jdbc: [629.5, 627.9, 650.5], jimmer: [672.4, 661.3, 678.6], storm: [674.3, 671.6, 678.3], hibernate: [688.8, 684.0, 691.3], jooq: [743.6, 739.8, 750.6], ktorm: [809.6, 799.9, 811.9], exposedDao: [814.1, 804.9, 821.7], exposed: [872.4, 867.2, 875.5]},
  },
  {
    id: 'joinWithMapping100',
    title: 'Three-table join · 100 rows',
    desc: 'The same join at 100 rows. Hydration cost starts to separate the field.',
    results: {jdbc: [733.0, 722.0, 741.1], storm: [814.8, 812.2, 838.4], jimmer: [827.2, 821.0, 844.7], jooq: [1009.6, 994.4, 1012.9], hibernate: [1079.8, 1068.8, 1091.1], exposed: [1088.8, 1061.2, 1097.5], ktorm: [1260.9, 1249.6, 1268.9], exposedDao: [1465.4, 1450.7, 1476.9]},
  },
  {
    id: 'joinWithMapping1000',
    title: 'Three-table join · 1,000 rows',
    desc: 'The same join at 1,000 rows. Row mapping now dominates the round trip.',
    results: {jdbc: [2413.1, 2406.8, 2452.4], storm: [2863.1, 2829.9, 2889.0], jimmer: [3008.4, 2986.2, 3041.1], exposed: [3794.2, 3720.5, 3812.3], jooq: [4664.1, 4581.9, 4754.9], hibernate: [5449.2, 5363.3, 5592.8], exposedDao: [5995.9, 5855.2, 6136.0], ktorm: [6796.5, 6773.3, 6959.0]},
  },
  {
    id: 'objectGraph',
    title: 'Object graph',
    desc: 'Load the owners of a city, each with their list of pets, grouped one-to-many.',
    results: {jdbc: [624.2, 621.8, 630.1], storm: [711.7, 702.4, 723.9], jooq: [893.6, 887.2, 899.3], exposedDao: [1299.7, 1285.9, 1308.1], hibernate: [1358.4, 1337.7, 1373.1], exposed: [1391.0, 1371.6, 1409.2], jimmer: [1611.2, 1593.0, 1645.7], ktorm: [2030.5, 1971.0, 2059.8]},
  },
  {
    id: 'manyToMany',
    title: 'Many-to-many',
    desc: 'Load the vets of a city, each with their list of specialties, through a coupling table.',
    results: {jdbc: [428.5, 427.3, 434.2], storm: [477.5, 476.6, 479.8], hibernate: [550.6, 546.8, 554.7], exposed: [719.6, 698.4, 726.2], ktorm: [764.6, 756.2, 771.0], exposedDao: [925.5, 919.7, 928.3], jooq: [1473.3, 1461.3, 1486.6], jimmer: [1594.5, 1586.1, 1607.5]},
  },
];
